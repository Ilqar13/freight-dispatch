package az.freight.scale;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.dto.OrderDto;
import az.freight.notification.NotificationHub;
import az.freight.notification.RecipientType;
import az.freight.service.assistant.PendingAction;
import az.freight.service.assistant.PendingActions;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Redis rejimi real Redis ilə (Docker konteyneri): ortaq sayğac, atomik layihə götürmə, JSON ilə Pub/Sub mesajı. */
@Testcontainers(disabledWithoutDocker = true)
class RedisScaleIntegrationTest {

    private static GenericContainer<?> redisContainer;
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeAll
    static void start() {
        redisContainer = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
        redisContainer.start();
        factory = new LettuceConnectionFactory(redisContainer.getHost(), redisContainer.getMappedPort(6379));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void stop() {
        if (factory != null) factory.destroy();
        if (redisContainer != null) redisContainer.stop();
    }

    @Test
    void counterIsSharedAndExpires() throws Exception {
        HitCounter a = new RedisHitCounter(redis, "t1:");
        HitCounter b = new RedisHitCounter(redis, "t1:");   // "başqa instans"
        assertThat(a.hit("ip", Duration.ofMillis(500))).isEqualTo(1);
        assertThat(b.hit("ip", Duration.ofMillis(500))).isEqualTo(2);
        assertThat(a.secondsLeft("ip", Duration.ofMillis(500))).isGreaterThanOrEqualTo(1);
        Thread.sleep(700);
        assertThat(b.hit("ip", Duration.ofMillis(500))).isEqualTo(1);
    }

    private PendingAction action(String id) {
        Instant now = Instant.now();
        OrderDto o = new OrderDto();
        o.setTons(10);
        o.setDestAddress("Gəncə");
        return new PendingAction(id, 7L, PendingAction.Kind.CREATE_ORDER, "xülasə", List.of(new PendingAction.Planned(o, true)),
                null, null, null, "req", now, now.plus(PendingActions.TTL));
    }

    @Test
    void pendingActionRoundTripsAndIsTakenOnce() throws Exception {
        PendingActions one = new RedisPendingActions(redis, json, Clock.systemUTC(), "t2:");
        PendingActions two = new RedisPendingActions(redis, json, Clock.systemUTC(), "t2:");
        PendingAction a = action("A-1");
        one.put(a);
        PendingAction read = two.current(7L).orElseThrow();
        assertThat(read.id()).isEqualTo("A-1");
        assertThat(read.orders().get(0).order().getDestAddress()).isEqualTo("Gəncə");
        assertThat(read.orders().get(0).manualOnly()).isTrue();

        // İki instans eyni anda təsdiqləyir: yalnız biri götürür
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger winners = new AtomicInteger();
        CompletableFuture<?>[] all = new CompletableFuture<?>[8];
        for (int i = 0; i < all.length; i++) {
            PendingActions s = i % 2 == 0 ? one : two;
            all[i] = CompletableFuture.runAsync(() -> {
                if (s.take(read)) winners.incrementAndGet();
            }, pool);
        }
        CompletableFuture.allOf(all).join();
        pool.shutdown();
        assertThat(winners.get()).isEqualTo(1);
        assertThat(one.current(7L)).isEmpty();

        one.markDone(7L, "A-1", "Sifariş yaradıldı");
        assertThat(two.recentlyDone(7L)).hasValueSatisfying(d -> assertThat(d.actionId()).isEqualTo("A-1"));
    }

    @Test
    void discardOnlyRemovesMatchingId() {
        PendingActions s = new RedisPendingActions(redis, json, Clock.systemUTC(), "t3:");
        s.put(action("B-2"));
        s.discard(7L, "başqa");
        assertThat(s.current(7L)).isPresent();
        s.discard(7L, "B-2");
        assertThat(s.current(7L)).isEmpty();
    }

    @Test
    void hubMessageSurvivesJson() throws Exception {
        var m = new NotificationHub.HubMessage("change", RecipientType.DRIVER, 5L, false, null, Map.of("entity", "ORDER", "id", 42));
        var back = RedisScaleConfig.fromJson(json.readTree(RedisScaleConfig.toJson(json, m)));
        assertThat(back.type()).isEqualTo(RecipientType.DRIVER);
        assertThat(back.recipientId()).isEqualTo(5L);
        assertThat(back.toAll()).isFalse();
        assertThat(json.writeValueAsString(back.data())).contains("\"entity\":\"ORDER\"");
    }
}
