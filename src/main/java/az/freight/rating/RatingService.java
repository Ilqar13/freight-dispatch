package az.freight.rating;

import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.Order;
import az.freight.enums.OrderStatus;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import az.freight.notification.NotificationService;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.DriverRepository;
import az.freight.repository.OrderRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rəylər: müştəri çatdırılmış sifarişə 1-5 ulduz və şərh verir (dəyişə bilər), dispetçer ortalamanı və sürücülər üzrə
 * balı görür. Sürücü rəy verilən anda sifarişin son maşınının sürücüsüdür (sonra maşın dəyişsə də rəy onda qalır).
 */
@Service
public class RatingService {

    /** Bu və daha aşağı bal "aşağı" sayılır: dispetçerə xəbər gedir. */
    static final int LOW = 2;

    private final OrderRatingRepository ratings;
    private final OrderRepository orders;
    private final AssignmentRepository assignments;
    private final DriverRepository drivers;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;

    public RatingService(OrderRatingRepository ratings, OrderRepository orders, AssignmentRepository assignments,
                         DriverRepository drivers, NotificationService notifications, JdbcTemplate jdbc) {
        this.ratings = ratings;
        this.orders = orders;
        this.assignments = assignments;
        this.drivers = drivers;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    public record RatingDto(long orderId, int stars, String comment, Instant createdAt, Instant updatedAt) {
        static RatingDto of(OrderRating r) {
            return r == null ? null : new RatingDto(r.getOrderId(), r.getStars(), r.getComment(), r.getCreatedAt(), r.getUpdatedAt());
        }
    }

    @Transactional
    public RatingDto rate(Customer c, long orderId, int stars, String comment) {
        Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Sifariş", orderId);
        if (o.getStatus() != OrderStatus.DELIVERED) {
            throw new ApiException(HttpStatus.CONFLICT, "Yalnız çatdırılmış sifarişi qiymətləndirmək olar");
        }
        if (stars < 1 || stars > 5) throw new ApiException(HttpStatus.BAD_REQUEST, "Qiymət 1-5 ulduz olmalıdır");
        String text = comment == null || comment.isBlank() ? null : comment.trim();
        if (text != null && text.length() > 1000) text = text.substring(0, 1000);

        OrderRating r = ratings.findById(orderId).orElse(null);
        boolean fresh = r == null;
        int before = fresh ? 0 : r.getStars();
        if (fresh) {
            r = new OrderRating();
            r.setOrderId(orderId);
            r.setCustomerId(c.getId());
            r.setDriverId(deliveringDriver(orderId));
        }
        r.setStars(stars);
        r.setComment(text);
        r.setUpdatedAt(Instant.now());
        ratings.save(r);
        LiveFeed.record(new LiveChange("RATING", orderId, orderId, null, c.getId(), null, fresh ? "CREATED" : "UPDATED"));

        // Aşağı qiymət (yeni və ya yaxşıdan pisə dəyişdi): dispetçer müştəri ilə əlaqə saxlasın
        if (stars <= LOW && (fresh || before > LOW)) {
            String ref = o.getOrderNo() != null ? o.getOrderNo() : "#" + o.getId();
            notifications.staffAlert(orderId, "RATING", "Aşağı qiymət: " + stars + " ulduz · " + ref,
                    o.getCustomerName() + (text == null ? "" : ": " + text));
        }
        return RatingDto.of(r);
    }

    @Transactional(readOnly = true)
    public RatingDto get(long orderId) {
        return RatingDto.of(ratings.findById(orderId).orElse(null));
    }

    @Transactional(readOnly = true)
    public RatingDto mine(Customer c, long orderId) {
        OrderRating r = ratings.findById(orderId).orElse(null);
        return r != null && c.getId().equals(r.getCustomerId()) ? RatingDto.of(r) : null;
    }

    // ------------------------------------------------------------------ dispetçer

    public record Row(long orderId, String orderNo, int stars, String comment, Instant updatedAt,
                      Long customerId, String customerName, Long driverId, String driverName) { }

    public record Page(List<Row> rows, long total) { }

    @Transactional(readOnly = true)
    public Page list(Integer maxStars, Long driverId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (maxStars != null) {
            where.append(" AND r.stars <= ?");
            args.add(maxStars);
        }
        if (driverId != null) {
            where.append(" AND r.driver_id = ?");
            args.add(driverId);
        }
        String from = " FROM order_rating r JOIN orders o ON o.id = r.order_id LEFT JOIN customer c ON c.id = r.customer_id"
                + " LEFT JOIN driver d ON d.id = r.driver_id";
        Long total = jdbc.queryForObject("SELECT count(*)" + from + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<Row> rows = jdbc.query("""
                SELECT r.order_id, o.order_no, r.stars, r.comment, r.updated_at, r.customer_id,
                       coalesce(c.name, o.customer_name) AS customer_name, r.driver_id, d.full_name AS driver_name
                """ + from + where + " ORDER BY r.updated_at DESC, r.order_id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new Row(rs.getLong("order_id"), rs.getString("order_no"), rs.getInt("stars"), rs.getString("comment"),
                        rs.getTimestamp("updated_at").toInstant(), (Long) rs.getObject("customer_id"), rs.getString("customer_name"),
                        (Long) rs.getObject("driver_id"), rs.getString("driver_name")),
                pageArgs.toArray());
        return new Page(rows, total == null ? 0 : total);
    }

    public record DriverStat(long driverId, String name, double average, long count, long low) { }

    /**
     * @param stars stars[i] — (i+1) ulduzlu rəylərin sayı
     */
    public record Summary(long count, double average, long[] stars, List<DriverStat> drivers) { }

    @Transactional(readOnly = true)
    public Summary summary() {
        long[] stars = new long[5];
        jdbc.query("SELECT stars, count(*) AS n FROM order_rating GROUP BY stars",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> stars[rs.getInt("stars") - 1] = rs.getLong("n"));
        long count = 0;
        double sum = 0;
        for (int i = 0; i < 5; i++) {
            count += stars[i];
            sum += stars[i] * (i + 1);
        }
        List<DriverStat> byDriver = jdbc.query("""
                SELECT r.driver_id, d.full_name, avg(r.stars) AS average, count(*) AS n,
                       count(*) FILTER (WHERE r.stars <= ?) AS low
                FROM order_rating r JOIN driver d ON d.id = r.driver_id
                GROUP BY r.driver_id, d.full_name
                ORDER BY avg(r.stars), count(*) DESC""",
                (rs, i) -> new DriverStat(rs.getLong("driver_id"), rs.getString("full_name"), round(rs.getDouble("average")),
                        rs.getLong("n"), rs.getLong("low")),
                LOW);
        return new Summary(count, count == 0 ? 0 : round(sum / count), stars, byDriver);
    }

    private Long deliveringDriver(long orderId) {
        Assignment a = assignments.findTopByOrderIdOrderByIdDesc(orderId).orElse(null);
        if (a == null) return null;
        return drivers.findFirstByTruckIdAndActiveTrue(a.getTruckId()).map(Driver::getId).orElse(null);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
