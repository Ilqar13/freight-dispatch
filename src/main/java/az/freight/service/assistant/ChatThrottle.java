package az.freight.service.assistant;

import az.freight.exception.ApiException;
import az.freight.scale.HitCounter;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;

/**
 * Müştəri üzrə sürüşən pəncərə limiti (dəqiqədə N mesaj). Köhnə qeydlər hər dəqiqədə bir silinir, ona görə xəritə
 * yalnız son dəqiqədə yazan müştəriləri saxlayır. Yaddaşdadır: bir server instansı üçündür (indiki quraşdırma);
 * bir neçə instansda limit hər instansa ayrıca tətbiq olunar.
 */
public class ChatThrottle {

    private static final long WINDOW_MS = 60_000;

    private final int maxPerMinute;
    private final Clock clock;
    private final HitCounter shared;
    private final Map<Long, Deque<Long>> calls = new ConcurrentHashMap<>();
    private volatile long lastSweep;

    public ChatThrottle(int maxPerMinute, Clock clock) {
        this.maxPerMinute = maxPerMinute;
        this.clock = clock;
        this.shared = null;
        this.lastSweep = clock.millis();
    }

    /** Bir neçə instans: bütün instanslar üçün ortaq sayğac (Redis), dəqiqəlik sabit pəncərə. */
    public ChatThrottle(int maxPerMinute, HitCounter shared) {
        this.maxPerMinute = maxPerMinute;
        this.clock = Clock.systemUTC();
        this.shared = shared;
        this.lastSweep = clock.millis();
    }

    public void acquire(Long key) {
        if (shared != null) {
            if (shared.hit("chat:" + key, Duration.ofMinutes(1)) > maxPerMinute) throw tooMany();
            return;
        }
        long now = clock.millis();
        boolean[] denied = {false};
        calls.compute(key, (k, q) -> {
            Deque<Long> d = q == null ? new ArrayDeque<>() : q;
            prune(d, now);
            if (d.size() >= maxPerMinute) denied[0] = true;
            else d.addLast(now);
            return d;
        });
        sweep(now);
        if (denied[0]) throw tooMany();
    }

    private static ApiException tooMany() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çox tez-tez yazırsınız, bir az gözləyin");
    }

    int trackedKeys() {
        return calls.size();
    }

    private void sweep(long now) {
        if (now - lastSweep < WINDOW_MS) return;
        lastSweep = now;
        for (Long k : calls.keySet()) {
            calls.computeIfPresent(k, (kk, d) -> {
                prune(d, now);
                return d.isEmpty() ? null : d;
            });
        }
    }

    private static void prune(Deque<Long> d, long now) {
        while (!d.isEmpty() && now - d.peekFirst() >= WINDOW_MS) d.pollFirst();
    }
}
