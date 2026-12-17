package az.freight.config;

import az.freight.enums.IncidentStatus;
import az.freight.enums.OrderStatus;
import az.freight.enums.TruckStatus;
import az.freight.notification.NotificationHub;
import az.freight.repository.IncidentRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.TruckRepository;
import az.freight.service.assistant.PendingActions;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Biznes göstəriciləri (Prometheus/Grafana üçün). HTTP gecikmə/xəta (http_server_requests), JVM, DB hovuzu (hikaricp)
 * Spring-in özündən gəlir; burada əlavə olaraq: gözləyən sifarişlər, açıq nasazlıqlar, SSE bağlantıları,
 * köməkçidə təsdiq gözləyən layihələr. DB göstəriciləri hər scrape-də sadə COUNT sorğusudur.
 */
@Component
public class BusinessMetrics implements MeterBinder {

    private final OrderRepository orders;
    private final IncidentRepository incidents;
    private final NotificationHub hub;
    private final PendingActions pending;
    private final TruckRepository trucks;

    /** Bu müddətdən köhnə GPS "solğun" sayılır (xəritə səhifəsi ilə eyni). */
    static final Duration GPS_STALE = Duration.ofMinutes(15);

    public BusinessMetrics(OrderRepository orders, IncidentRepository incidents, NotificationHub hub, PendingActions pending,
                           TruckRepository trucks) {
        this.trucks = trucks;
        this.orders = orders;
        this.incidents = incidents;
        this.hub = hub;
        this.pending = pending;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (OrderStatus s : new OrderStatus[]{OrderStatus.CREATED, OrderStatus.TRUCK_ASSIGNED, OrderStatus.IN_TRANSIT, OrderStatus.BREAKDOWN}) {
            Gauge.builder("freight.orders", orders, r -> r.countByStatus(s))
                    .tag("status", s.name()).description("Sifarişlər statusa görə").register(registry);
        }
        for (TruckStatus s : TruckStatus.values()) {
            Gauge.builder("freight.trucks", trucks, r -> r.countByStatus(s))
                    .tag("status", s.name()).description("Maşınlar statusa görə").register(registry);
        }
        Gauge.builder("freight.trucks.gps.stale", trucks, r -> r.countStalePositions(Instant.now().minus(GPS_STALE)))
                .description("GPS-i 15 dəqiqədən köhnə olan işlək maşınlar").register(registry);
        Gauge.builder("freight.incidents.awaiting", incidents, r -> r.countByStatus(IncidentStatus.AWAITING_TRUCK))
                .description("Əvəzedici maşın gözləyən nasazlıqlar").register(registry);
        Gauge.builder("freight.sse.connections", hub, NotificationHub::connections)
                .description("Açıq canlı bağlantılar (bu instans)").register(registry);
        Gauge.builder("freight.assistant.pending", pending, PendingActions::size)
                .description("Köməkçidə təsdiq gözləyən layihələr (bu instans)").register(registry);
    }
}
