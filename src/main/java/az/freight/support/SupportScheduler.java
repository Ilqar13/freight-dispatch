package az.freight.support;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hər 15 saniyə: susan operatordan müraciəti geri alır, susan müştərinin söhbətini bağlayır, növbəni paylayır. */
@Component
@ConditionalOnProperty(name = "support.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SupportScheduler {

    private static final Logger log = LoggerFactory.getLogger(SupportScheduler.class);

    private final SupportService service;

    public SupportScheduler(SupportService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${support.tick-seconds:15}", initialDelayString = "${support.tick-seconds:15}", timeUnit = TimeUnit.SECONDS)
    @SchedulerLock(name = "support-tick", lockAtMostFor = "PT1M")
    public void tick() {
        try {
            int released = service.releaseSilent();
            int closed = service.closeIdle();
            int routed = service.routeWaiting();
            if (released + closed + routed > 0) {
                log.info("Canlı dəstək: {} müraciət növbəyə qaytarıldı, {} bağlandı, {} operatora verildi", released, closed, routed);
            }
        } catch (RuntimeException e) {
            log.warn("Canlı dəstək yoxlaması alınmadı: {}", e.getMessage());
        }
    }
}
