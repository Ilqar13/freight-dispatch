package az.freight.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * Audit jurnalının bir sətri.
 *
 * @param changes {@code {"sahə": {"from": "...", "to": "..."}}}; gizli sahələr (parol, PİN, 2FA açarı) "***" kimi
 */
public record AuditEntryDto(long id, Instant at, String actor, String actorType, String action, String entityType,
                            Long entityId, String summary, JsonNode changes) {
}
