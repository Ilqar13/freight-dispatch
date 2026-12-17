package az.freight.scale;

import az.freight.notification.NotificationHub;
import az.freight.notification.RecipientType;
import az.freight.service.assistant.PendingActions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Bir neçə instans rejimi (app.redis.enabled=true, REDIS_HOST...): limitlər, köməkçinin layihələri və canlı
 * bildirişlər Redis üzərindən ortaqdır. Planlı işlər isə ShedLock ilə (DB) bir instansda işləyir.
 */
@Configuration
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true")
public class RedisScaleConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisScaleConfig.class);
    static final String HUB_CHANNEL = "hub";

    private final String prefix;

    public RedisScaleConfig(@Value("${app.redis.prefix:freight:}") String prefix) {
        this.prefix = prefix;
    }

    @Bean
    public HitCounter hitCounter(StringRedisTemplate redis) {
        return new RedisHitCounter(redis, prefix + "count:");
    }

    @Bean
    public PendingActions assistantPendingActions(StringRedisTemplate redis, ObjectMapper json) {
        return new RedisPendingActions(redis, json, Clock.systemUTC(), prefix + "assistant:");
    }

    /** SSE: hadisə Pub/Sub ilə bütün instanslara gedir, hər biri öz brauzerlərinə çatdırır. */
    @Bean
    public RedisMessageListenerContainer hubListener(RedisConnectionFactory factory, StringRedisTemplate redis,
                                                     NotificationHub hub, ObjectMapper json) {
        ChannelTopic topic = new ChannelTopic(prefix + HUB_CHANNEL);
        RedisMessageListenerContainer c = new RedisMessageListenerContainer();
        c.setConnectionFactory(factory);
        c.addMessageListener((message, pattern) -> {
            try {
                JsonNode m = json.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                hub.deliver(fromJson(m));
            } catch (Exception e) {
                log.debug("Hub mesajı oxunmadı: {}", e.getMessage());
            }
        }, topic);
        hub.useFanout(m -> {
            try {
                redis.convertAndSend(topic.getTopic(), toJson(json, m));
            } catch (Exception e) {
                // Redis əlçatmazdırsa heç olmasa bu instansın brauzerlərinə çatdır
                log.warn("Redis Pub/Sub alınmadı, yalnız yerli çatdırılma: {}", e.getMessage());
                hub.deliver(m);
            }
        });
        return c;
    }

    static String toJson(ObjectMapper json, NotificationHub.HubMessage m) throws Exception {
        ObjectNode n = json.createObjectNode()
                .put("event", m.event())
                .put("type", m.type().name())
                .put("toAll", m.toAll());
        if (m.recipientId() != null) n.put("recipientId", m.recipientId());
        if (m.id() != null) n.put("id", m.id());
        n.set("data", json.valueToTree(m.data()));
        return json.writeValueAsString(n);
    }

    static NotificationHub.HubMessage fromJson(JsonNode n) {
        return new NotificationHub.HubMessage(
                n.path("event").asText(),
                RecipientType.valueOf(n.path("type").asText()),
                n.hasNonNull("recipientId") ? n.get("recipientId").asLong() : null,
                n.path("toAll").asBoolean(false),
                n.hasNonNull("id") ? n.get("id").asText() : null,
                n.get("data"));
    }
}
