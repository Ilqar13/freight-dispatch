package az.freight.service.assistant;

import az.freight.autopilot.AutopilotStore;
import az.freight.service.AssistantService;
import az.freight.service.CustomerService;
import az.freight.service.FleetPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import az.freight.scale.HitCounter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Köməkçinin hissələrini bir yerdə yığır. Parametrlər: application.yml → assistant.* */
@Configuration
public class AssistantConfig {

    private final Clock clock = Clock.systemUTC();

    /** Tək instans: yaddaşda. app.redis.enabled=true olanda RedisScaleConfig öz bean-ini verir. */
    @Bean
    @ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
    public PendingActions assistantPendingActions() {
        return new InMemoryPendingActions(clock);
    }

    @Bean
    public AssistantTools assistantTools(CustomerService customers, FleetPlanner planner, AutopilotStore autopilot, ObjectMapper json,
                                         PendingActions pendingActions, az.freight.geo.GeoService geo,
                                         az.freight.pricing.QuoteService quotes, az.freight.payment.PaymentService payments,
                                         @Value("${assistant.adr-policy:UN nömrəsi ilə qəbul olunur. Qəbul etmədiyimiz siniflər: 1 (partlayıcı), 6.2 (yoluxucu), 7 (radioaktiv)}") String adrPolicy) {
        return new AssistantTools(customers, planner, autopilot, json, pendingActions, adrPolicy, geo, quotes, payments);
    }

    @Bean
    public AssistantService assistantService(AssistantTools assistantTools, ObjectMapper json, HitCounter hitCounter,
                                             @Value("${app.redis.enabled:false}") boolean redis,
                                             @Value("${assistant.provider:anthropic}") String provider,
                                             @Value("${assistant.api-key:}") String apiKey,
                                             @Value("${assistant.model:}") String model,
                                             @Value("${assistant.api-url:}") String apiUrl,
                                             @Value("${assistant.connect-timeout:5s}") Duration connectTimeout,
                                             @Value("${assistant.read-timeout:40s}") Duration readTimeout,
                                             @Value("${assistant.total-timeout:60s}") Duration totalTimeout,
                                             @Value("${assistant.max-per-minute:12}") int maxPerMinute) {
        LlmClient llm = LlmClients.create(provider, apiKey, model, apiUrl, json, connectTimeout, readTimeout);
        return new AssistantService(llm, apiKey != null && !apiKey.isBlank(), assistantTools,
                redis ? new ChatThrottle(maxPerMinute, hitCounter) : new ChatThrottle(maxPerMinute, clock), json, totalTimeout, clock);
    }
}
