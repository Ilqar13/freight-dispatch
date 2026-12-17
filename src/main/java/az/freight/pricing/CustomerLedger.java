package az.freight.pricing;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Müştərinin tarixçəsi və borcları (endirim və "borcum nə qədərdir?" üçün). Yalnız oxuyur. */
@Component
public class CustomerLedger {

    static final Duration GRACE = Duration.ofDays(3);

    private final JdbcTemplate jdbc;

    public CustomerLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param delivered      bütün çatdırılmış sifarişlər
     * @param deliveredYear  son 365 gündə çatdırılmış
     * @param cancelled      ləğv olunmuş
     * @param total          bütün sifarişlər (ləğv daxil)
     * @param spend          çatdırılmış sifarişlərin yekun qiyməti (AZN)
     */
    public record Stats(long delivered, long deliveredYear, long cancelled, long total, double spend) {
        public boolean firstOrder() {
            return total == 0;
        }
    }

    public Stats stats(long customerId) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE status = 'DELIVERED')                                            AS delivered,
                       count(*) FILTER (WHERE status = 'DELIVERED' AND created_at > now() - interval '365 days') AS delivered_year,
                       count(*) FILTER (WHERE status = 'CANCELLED')                                            AS cancelled,
                       count(*)                                                                                 AS total,
                       coalesce(sum(price) FILTER (WHERE status = 'DELIVERED'), 0)                              AS spend
                FROM orders WHERE customer_id = ?""",
                (rs, i) -> new Stats(rs.getLong("delivered"), rs.getLong("delivered_year"), rs.getLong("cancelled"),
                        rs.getLong("total"), rs.getDouble("spend")),
                customerId);
    }

    /**
     * Ödənilməmiş sifariş.
     *
     * @param due  son ödəniş günü: çatdırılma + ödəniş müddəti (gün). Çatdırılmayıbsa null (hələ tələb olunmur)
     */
    public record Unpaid(long orderId, String orderNo, String status, double amount, String paymentMethod,
                         Instant deliveredAt, Instant due) {
        /** Son tarixdən sonra 3 gün güzəşt (bank köçürməsi gecikə bilər, nağdı dispetçer gec qeyd edə bilər). */
        public boolean overdue(Instant now) {
            return due != null && now.isAfter(due.plus(GRACE));
        }
    }

    /**
     * Müştərinin özünün borcu: ödənilməmiş və ya qismən ödənilmiş qalıq. Daşıma haqqını alıcı ödəyirsə (payer=RECEIVER),
     * bu, müştərinin borcu sayılmır.
     */
    public List<Unpaid> unpaid(long customerId, int termsDays) {
        return jdbc.query("""
                SELECT o.id, o.order_no, o.status, o.price - coalesce(o.paid_amount, 0) AS due, o.payment_method, o.delivered_at
                FROM orders o
                WHERE o.customer_id = ? AND o.payment_status IN ('UNPAID', 'PARTIAL') AND o.status <> 'CANCELLED'
                  AND o.price IS NOT NULL AND coalesce(o.payer, 'SENDER') <> 'RECEIVER'
                ORDER BY o.id""",
                (rs, i) -> {
                    Timestamp d = rs.getTimestamp("delivered_at");
                    Instant delivered = d == null ? null : d.toInstant();
                    Instant due = delivered == null ? null : delivered.plus(Duration.ofDays(Math.max(0, termsDays)));
                    return new Unpaid(rs.getLong("id"), rs.getString("order_no"), rs.getString("status"),
                            Math.round(rs.getDouble("due") * 100) / 100.0, rs.getString("payment_method"), delivered, due);
                },
                customerId);
    }
}
