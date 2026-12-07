package az.freight.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Təyinat alqoritminin bütün parametrləri (application.yml → dispatch.*).
 * replacementRetrySeconds-i @Scheduled annotasiyası da birbaşa oxuyur (annotasiya bean götürə bilmir).
 */
@ConfigurationProperties(prefix = "dispatch")
public record DispatchProperties(
        @DefaultValue("10") int candidateLimit,
        @DefaultValue("15") int maxPositionAgeMinutes,
        @DefaultValue("8") double wastePenaltyPerTon,
        @DefaultValue("2") double urgentWastePenaltyPerTon,
        @DefaultValue("60") double urgentMinutesWeight,
        @DefaultValue("30") int replacementRetrySeconds,
        @DefaultValue("true") boolean requireDriver) {}
