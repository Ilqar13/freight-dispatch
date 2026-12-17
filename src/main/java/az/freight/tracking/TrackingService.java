package az.freight.tracking;

import az.freight.config.RoutingProperties;
import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.entity.Truck;
import az.freight.enums.AssignmentKind;
import az.freight.enums.OrderStatus;
import az.freight.exception.ResourceNotFoundException;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.TruckRepository;
import az.freight.util.GeoUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Müştəri üçün "maşın haradadır, nə vaxt çatır". Yalnız öz aktiv sifarişinin maşınının yeri göstərilir:
 * nömrə, sürücü və digər maşınlar haqqında heç nə verilmir. GPS 15 dəqiqədən köhnədirsə çatma vaxtı göstərilmir.
 */
@Service
public class TrackingService {

    static final Duration STALE = Duration.ofMinutes(15);

    private final OrderRepository orders;
    private final AssignmentRepository assignments;
    private final TruckRepository trucks;
    private final RoutingProperties routing;
    private final Clock clock;

    @Autowired
    public TrackingService(OrderRepository orders, AssignmentRepository assignments, TruckRepository trucks,
                           RoutingProperties routing) {
        this(orders, assignments, trucks, routing, Clock.systemUTC());
    }

    TrackingService(OrderRepository orders, AssignmentRepository assignments, TruckRepository trucks,
                    RoutingProperties routing, Clock clock) {
        this.orders = orders;
        this.assignments = assignments;
        this.trucks = trucks;
        this.routing = routing;
        this.clock = clock;
    }

    /**
     * @param target PICKUP — maşın yükə gəlir, DEST — yük təyinata gedir, null — maşın dayanıb (nasazlıq)
     * @param km     yol ilə təxmini məsafə
     */
    public record TrackingDto(boolean visible, String target, Instant etaAt, Double km, Instant updatedAt, boolean stale,
                              Double lat, Double lon) {
        static TrackingDto hidden() {
            return new TrackingDto(false, null, null, null, null, false, null, null);
        }
    }

    @Transactional(readOnly = true)
    public TrackingDto forCustomer(Customer c, long orderId) {
        Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Sifariş", orderId);
        OrderStatus s = o.getStatus();
        if (s != OrderStatus.TRUCK_ASSIGNED && s != OrderStatus.IN_TRANSIT && s != OrderStatus.BREAKDOWN) return TrackingDto.hidden();
        Assignment a = assignments.findTopByOrderIdOrderByIdDesc(orderId).orElse(null);
        if (a == null) return TrackingDto.hidden();
        Truck t = trucks.findById(a.getTruckId()).orElse(null);
        if (t == null || (t.getLat() == 0 && t.getLon() == 0)) return TrackingDto.hidden();

        Instant now = clock.instant();
        Instant updated = t.getPositionUpdatedAt();
        boolean stale = updated == null || updated.isBefore(now.minus(STALE));

        String target;
        double toLat;
        double toLon;
        if (s == OrderStatus.IN_TRANSIT) {
            target = "DEST";
            toLat = o.getDestLat();
            toLon = o.getDestLon();
        } else if (s == OrderStatus.TRUCK_ASSIGNED || a.getKind() == AssignmentKind.REPLACEMENT) {
            // Yükə gəlir: əvəzedici maşın nasazlıq nöqtəsinə, adi təyinat yükləmə ünvanına
            target = "PICKUP";
            toLat = a.getPickupLat() != null ? a.getPickupLat() : o.loadLat();
            toLon = a.getPickupLon() != null ? a.getPickupLon() : o.loadLon();
        } else {
            return new TrackingDto(true, null, null, null, updated, stale, t.getLat(), t.getLon());   // dayanıb, əvəzedici axtarılır
        }
        double km = GeoUtils.haversineKm(t.getLat(), t.getLon(), toLat, toLon) * Math.max(1.0, routing.roadFactor());
        km = Math.round(km * 10) / 10.0;
        Instant eta = null;
        if (!stale && routing.averageSpeedKmh() > 0) {
            eta = now.plusSeconds(Math.round(km / routing.averageSpeedKmh() * 3600));
        }
        return new TrackingDto(true, target, eta, km, updated, stale, t.getLat(), t.getLon());
    }
}
