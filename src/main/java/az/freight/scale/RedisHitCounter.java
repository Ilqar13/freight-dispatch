package az.freight.scale;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** Bütün instanslar üçün ortaq sayğac: INCR + ilk müraciətdə EXPIRE (atomik Lua). */
public class RedisHitCounter implements HitCounter {

    private static final DefaultRedisScript<Long> INCR = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "return n", Long.class);

    private final StringRedisTemplate redis;
    private final String prefix;

    public RedisHitCounter(StringRedisTemplate redis, String prefix) {
        this.redis = redis;
        this.prefix = prefix;
    }

    @Override
    public long hit(String key, Duration window) {
        Long n = redis.execute(INCR, List.of(prefix + key), String.valueOf(window.toMillis()));
        return n == null ? 0 : n;
    }

    @Override
    public long secondsLeft(String key, Duration window) {
        Long ms = redis.getExpire(prefix + key, java.util.concurrent.TimeUnit.MILLISECONDS);
        return ms == null || ms < 0 ? 1 : Math.max(1, ms / 1000);
    }

    @Override
    public void reset() {
        var keys = redis.keys(prefix + "*");   // yalnız testlər üçün
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
    }
}
