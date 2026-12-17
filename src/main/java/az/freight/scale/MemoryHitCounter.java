package az.freight.scale;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Yaddaşda sayğac (tək instans). Köhnə pəncərələr {@link #purge()} ilə silinir. */
public class MemoryHitCounter implements HitCounter {

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public MemoryHitCounter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public long hit(String key, Duration window) {
        long now = clock.millis();
        long len = window.toMillis();
        Window w = windows.compute(key, (k, old) -> old == null || now - old.start >= len ? new Window(now, len) : old);
        return w.hit();
    }

    @Override
    public long secondsLeft(String key, Duration window) {
        Window w = windows.get(key);
        if (w == null) return 0;
        return Math.max(1, (w.start + w.length - clock.millis()) / 1000);
    }

    @Override
    public void reset() {
        windows.clear();
    }

    /** Bitmiş pəncərələri silir ki, yaddaş böyüməsin (hər 10 dəqiqədən bir çağırılır). */
    public void purge() {
        long now = clock.millis();
        windows.entrySet().removeIf(e -> now - e.getValue().start >= e.getValue().length);
    }

    int size() {
        return windows.size();
    }

    private static final class Window {
        final long start;
        final long length;
        private long count;

        Window(long start, long length) {
            this.start = start;
            this.length = length;
        }

        synchronized long hit() {
            return ++count;
        }
    }
}
