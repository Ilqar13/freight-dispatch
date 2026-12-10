package az.freight.live;

import az.freight.notification.NotificationHub;
import az.freight.notification.RecipientType;
import jakarta.annotation.PreDestroy;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Canlı yeniləmə: dəyişiklikləri tranzaksiya bitənə qədər yığır, uğurla bitəndə (afterCommit) alıcılara
 * SSE "change" hadisəsi göndərir. Alıcılar:
 * <ul>
 *   <li>dispetçerlər — hər şey;</li>
 *   <li>müştəri — yalnız öz sifarişi və öz profili;</li>
 *   <li>sürücü — öz profili, öz maşınının sifarişləri; sifariş dəyişəndə hamı (boş sifarişlər siyahısı).</li>
 * </ul>
 * Brauzerə məlumat getmir, yalnız "nə dəyişdi" (növ + id); səhifə təzə məlumatı öz icazəsi ilə REST-dən çəkir.
 * Göndərmə ayrıca tək axında gedir: sorğunu ləngitmir, SSE yazıları da bir-birinə qarışmır.
 */
@Component
public class LiveFeed {

    private static final Logger log = LoggerFactory.getLogger(LiveFeed.class);
    private static volatile LiveFeed instance;

    private final NotificationHub hub;
    private final JdbcTemplate jdbc;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-feed");
        t.setDaemon(true);
        return t;
    });

    public LiveFeed(NotificationHub hub, JdbcTemplate jdbc) {
        this.hub = hub;
        this.jdbc = jdbc;
        instance = this;
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }

    /** JPA dinləyicisi və JDBC ilə yazan kod (avtopilot) buradan xəbər verir. */
    public static void record(LiveChange change) {
        LiveFeed feed = instance;
        if (feed != null && change != null) feed.collect(change);
    }

    // ------------------------------------------------------------------ tranzaksiya ilə yığma

    private static final Object BATCH_KEY = LiveFeed.class.getName() + ".batch";

    private void collect(LiveChange change) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatch(List.of(change));
            return;
        }
        @SuppressWarnings("unchecked")
        Set<LiveChange> batch = (Set<LiveChange>) TransactionSynchronizationManager.getResource(BATCH_KEY);
        if (batch == null) {
            Set<LiveChange> created = new LinkedHashSet<>();
            TransactionSynchronizationManager.bindResource(BATCH_KEY, created);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(List.copyOf(created));
                }

                @Override
                public void afterCompletion(int status) {
                    if (TransactionSynchronizationManager.hasResource(BATCH_KEY)) {
                        TransactionSynchronizationManager.unbindResource(BATCH_KEY);
                    }
                }
            });
            batch = created;
        }
        batch.add(change);
    }

    private void dispatch(Collection<LiveChange> changes) {
        if (changes.isEmpty() || hub.connections() == 0) return;
        try {
            sender.execute(() -> changes.forEach(this::deliver));
        } catch (RuntimeException e) {
            log.debug("Canlı yeniləmə göndərilmədi: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ alıcılar

    private void deliver(LiveChange c) {
        try {
            LiveChange.Payload p = c.payload();
            hub.publishChange(RecipientType.STAFF, null, p);
            if ("AUTOPILOT".equals(c.entity()) || "TRUCK".equals(c.entity())) return;   // yalnız dispetçer üçün

            Set<Long> customers = new HashSet<>();
            if (c.customerId() != null) customers.add(c.customerId());
            if (c.orderId() != null && !"CUSTOMER".equals(c.entity())) customerOfOrder(c.orderId(), customers);
            customers.forEach(id -> hub.publishChange(RecipientType.CUSTOMER, id, p));

            if ("CUSTOMER".equals(c.entity())) return;
            if ("ORDER".equals(c.entity())) {
                // Status dəyişdi: boş sifarişlər siyahısı bütün sürücülərdə yenilənməlidir
                hub.publishChangeToAll(RecipientType.DRIVER, p);
                return;
            }
            Set<Long> drivers = new HashSet<>();
            if (c.driverId() != null) drivers.add(c.driverId());
            if (c.truckId() != null) driversOfTruck(c.truckId(), drivers);
            if (c.orderId() != null) {
                Long truck = lastTruckOfOrder(c.orderId());
                if (truck != null) driversOfTruck(truck, drivers);
            }
            drivers.forEach(id -> hub.publishChange(RecipientType.DRIVER, id, p));
        } catch (RuntimeException e) {
            log.debug("Canlı yeniləmə alıcıları tapılmadı ({}): {}", c, e.getMessage());
        }
    }

    private void customerOfOrder(long orderId, Set<Long> out) {
        out.addAll(jdbc.queryForList(
                "SELECT customer_id FROM orders WHERE id = ? AND customer_id IS NOT NULL", Long.class, orderId));
    }

    private Long lastTruckOfOrder(long orderId) {
        List<Long> ids = jdbc.queryForList(
                "SELECT truck_id FROM assignment WHERE order_id = ? ORDER BY id DESC LIMIT 1", Long.class, orderId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private void driversOfTruck(long truckId, Set<Long> out) {
        out.addAll(jdbc.queryForList("SELECT id FROM driver WHERE truck_id = ? AND active", Long.class, truckId));
    }
}
