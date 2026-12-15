package az.freight.scale;

import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/** Tək instans rejimi (default): limit sayğacları yaddaşda. app.redis.enabled=true olanda {@link RedisScaleConfig}. */
@Configuration
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
public class MemoryScaleConfig {

    private final MemoryHitCounter counter = new MemoryHitCounter(Clock.systemUTC());

    @Bean
    public HitCounter hitCounter() {
        return counter;
    }

    /** Bitmiş pəncərələri sil (hər instansın öz yaddaşı: ShedLock lazım deyil). */
    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    public void purgeCounters() {
        counter.purge();
    }
}
