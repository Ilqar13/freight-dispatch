package az.freight.scale;

import az.freight.service.assistant.PendingAction;
import az.freight.service.assistant.PendingActions;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Köməkçinin təsdiq gözləyən layihələri Redis-də: istənilən instans təsdiqləyə bilər. Açar müştəri başınadır,
 * TTL 30 dəq. Götürmə (take) atomikdir: id uyğun gəlirsə silinir, iki paralel təsdiqdən yalnız biri qalib gəlir.
 */
public class RedisPendingActions implements PendingActions {

    /** Açarda bu id-li layihə varsa sil: 1, yoxsa 0. */
    private static final DefaultRedisScript<Long> DELETE_IF_ID = new DefaultRedisScript<>(
            "local v = redis.call('GET', KEYS[1]) "
                    + "if v and cjson.decode(v)['id'] == ARGV[1] then redis.call('DEL', KEYS[1]) return 1 end "
                    + "return 0", Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Clock clock;
    private final String prefix;

    public RedisPendingActions(StringRedisTemplate redis, ObjectMapper json, Clock clock, String prefix) {
        this.redis = redis;
        this.json = json;
        this.clock = clock;
        this.prefix = prefix;
    }

    private String key(Long customerId) {
        return prefix + "pending:" + customerId;
    }

    private String doneKey(Long customerId) {
        return prefix + "done:" + customerId;
    }

    @Override
    public Instant now() {
        return clock.instant();
    }

    @Override
    public void put(PendingAction a) {
        Duration ttl = Duration.between(clock.instant(), a.expiresAt());
        if (ttl.isNegative() || ttl.isZero()) return;
        redis.opsForValue().set(key(a.customerId()), write(a), ttl);
    }

    @Override
    public Optional<PendingAction> current(Long customerId) {
        String v = redis.opsForValue().get(key(customerId));
        if (v == null) return Optional.empty();
        PendingAction a = read(v, PendingAction.class);
        return a == null || !a.expiresAt().isAfter(clock.instant()) ? Optional.empty() : Optional.of(a);
    }

    @Override
    public boolean take(PendingAction a) {
        Long n = redis.execute(DELETE_IF_ID, List.of(key(a.customerId())), a.id());
        return n != null && n == 1;
    }

    @Override
    public void restore(PendingAction a) {
        Duration ttl = Duration.between(clock.instant(), a.expiresAt());
        if (ttl.isNegative() || ttl.isZero()) return;
        redis.opsForValue().setIfAbsent(key(a.customerId()), write(a), ttl);
    }

    @Override
    public void discard(Long customerId, String actionId) {
        redis.execute(DELETE_IF_ID, List.of(key(customerId)), actionId);
    }

    @Override
    public void markDone(Long customerId, String actionId, String text) {
        redis.opsForValue().set(doneKey(customerId), write(new Done(actionId, text, clock.instant())), TTL);
    }

    @Override
    public Optional<Done> recentlyDone(Long customerId) {
        String v = redis.opsForValue().get(doneKey(customerId));
        return v == null ? Optional.empty() : Optional.ofNullable(read(v, Done.class));
    }

    @Override
    public int size() {
        int n = 0;
        try (Cursor<String> c = redis.scan(ScanOptions.scanOptions().match(prefix + "pending:*").count(500).build())) {
            while (c.hasNext()) {
                c.next();
                n++;
            }
        }
        return n;
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("Layihə Redis-ə yazılmadı", e);
        }
    }

    private <T> T read(String v, Class<T> type) {
        try {
            return json.readValue(v, type);
        } catch (Exception e) {
            return null;   // köhnə/korlanmış qeyd: yoxdur kimi davran
        }
    }
}
