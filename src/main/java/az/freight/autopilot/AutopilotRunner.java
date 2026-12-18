package az.freight.autopilot;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.enums.OrderEventType;
import az.freight.event.OrderEventLoggedEvent;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Avtopilotu nə vaxt işə salmaq:
 *  - hər dəqiqə (autopilot.tick-seconds): müddəti keçmiş təsdiqlər + gözləyən sifarişlər;
 *  - dərhal: yeni sifariş yarananda, sifariş hovuza qayıdanda, maşın boşalanda (çatdırıldı/ləğv).
 * Bir anda yalnız bir keçid işləyir (kilid), ona görə eyni maşın iki sifarişə verilmir.
 */
@Component
public class AutopilotRunner {

    private static final Logger log = LoggerFactory.getLogger(AutopilotRunner.class);
    private static final int BATCH = 200;

    private final AutopilotService service;
    private final AutopilotStore store;
    private final ReentrantLock lock = new ReentrantLock();

    public AutopilotRunner(AutopilotService service, AutopilotStore store) {
        this.service = service;
        this.store = store;
    }

    @SchedulerLock(name = "autopilot-tick", lockAtMostFor = "PT10M", lockAtLeastFor = "PT5S")
    @Scheduled(fixedDelayString = "${autopilot.tick-seconds:60}", initialDelayString = "${autopilot.tick-seconds:60}",
            timeUnit = TimeUnit.SECONDS)
    public void tick() {
        runAll();
    }

    /**
     * Dispetçer/sürücü sifarişi hovuza qaytardı: "əl ilə idarə" qərarı qaytarma ilə EYNİ tranzaksiyada yazılır.
     * Əvvəl commit-dən sonra yazılırdı və arada paralel keçid sifarişi dərhal yenidən təyin edə bilirdi.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void beforeRelease(OrderEventLoggedEvent e) {
        if (e.type() != OrderEventType.RELEASED || AutopilotService.ACTOR.equals(e.actor())) return;
        try {
            service.onReleased(e.orderId());
        } catch (RuntimeException ex) {
            log.warn("Avtopilot: qaytarılan sifariş #{} yoxlanmadı: {}", e.orderId(), ex.getMessage());
        }
    }

    /** Sifariş hadisələri (commit-dən sonra, ayrıca axında). */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderEvent(OrderEventLoggedEvent e) {
        if (AutopilotService.ACTOR.equals(e.actor()) && e.type() != OrderEventType.RELEASED) return;   // öz addımlarımız
        try {
            switch (e.type()) {
                case CREATED -> runOne(e.orderId());
                case RELEASED -> {
                    // Avtopilotun özü geri aldısa (cavab vermədi) — növbəti maşın; başqası qaytarıbsa, qərar artıq
                    // eyni tranzaksiyada verilib (beforeRelease): "əl ilə idarə" deyilsə davam
                    boolean go = AutopilotService.ACTOR.equals(e.actor()) || !store.isManualOnly(e.orderId());
                    if (go) runOne(e.orderId());
                }
                // Maşın boşaldı: gözləyən sifarişlərə yenidən bax
                case DELIVERED, CANCELLED -> runAll();
                default -> { }
            }
        } catch (RuntimeException ex) {
            log.warn("Avtopilot hadisəni emal etmədi (sifariş #{}, {}): {}", e.orderId(), e.type(), ex.getMessage());
        }
    }

    /** Bütün keçid: əvvəl vaxtı keçmiş təsdiqlər, sonra gözləyən sifarişlər. */
    public void runAll() {
        if (!lock.tryLock()) return;   // başqa keçid gedir — o, hamısına baxacaq
        try {
            AutopilotSettings s = store.settings();
            if (s.mode() == AutopilotMode.OFF) return;
            for (AutopilotStore.Expired e : store.expired()) {
                safely(e.orderId(), () -> {
                    if (service.expire(e, s)) service.process(e.orderId(), s, Instant.now());
                });
            }
            List<Long> pending = store.pendingOrders(BATCH);
            for (Long id : pending) {
                safely(id, () -> service.process(id, s, Instant.now()));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Bir sifariş (hadisədən dərhal sonra). Kilid tutulubsa qısa gözləyir; alınmasa növbəti dəqiqəlik keçid baxacaq. */
    public void runOne(long orderId) {
        withLock(() -> {
            AutopilotSettings s = store.settings();
            safely(orderId, () -> service.process(orderId, s, Instant.now()));
            return Boolean.TRUE;
        });
    }

    private <T> T withLock(java.util.function.Supplier<T> work) {
        boolean locked = false;
        try {
            locked = lock.tryLock(20, TimeUnit.SECONDS);
            if (!locked) {
                log.debug("Avtopilot məşğuldur, növbəti keçidə saxlanıldı");
                return null;
            }
            return work.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (locked) lock.unlock();
        }
    }

    private static void safely(long orderId, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ex) {
            // Məs. maşını eyni anda dispetçer götürdü (409) — növbəti keçiddə yenidən baxılacaq
            log.info("Avtopilot sifariş #{} üzrə addımı ötürdü: {}", orderId, ex.getMessage());
        }
    }
}
