package az.freight.dto;

import az.freight.service.assistant.PendingAction;
import java.time.Instant;

/**
 * Müştərinin təsdiqini gözləyən köməkçi əməliyyatı. Tətbiq {@code summary}-ni kartda göstərir və
 * "Təsdiq et" düyməsində {@code POST /customer/assistant/actions/{id}/confirm} çağırır.
 *
 * @param kind {@code CREATE_ORDER} | {@code CANCEL_ORDER}
 */
public record PendingActionDto(String id, String kind, String summary, Instant expiresAt) {

    public static PendingActionDto of(PendingAction a) {
        return a == null ? null : new PendingActionDto(a.id(), a.kind().name(), a.summary(), a.expiresAt());
    }
}
