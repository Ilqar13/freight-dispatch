package az.freight.service.assistant;

import az.freight.dto.OrderDto;
import java.time.Instant;
import java.util.List;

/**
 * Serverdə saxlanan, müştəri təsdiqini gözləyən əməliyyat. Müştəri məhz bu obyekti təsdiqləyir: model təsdiqdən
 * sonra başqa parametr göndərə bilməz, çünki icra olunan sifariş layihə hazırlananda dondurulub.
 */
public record PendingAction(String id, Long customerId, Kind kind, String summary,
                            List<Planned> orders, Long cancelOrderId, String cancelOrderNo, String cancelReason,
                            String requestId, Instant createdAt, Instant expiresAt) {

    public enum Kind { CREATE_ORDER, CANCEL_ORDER }

    /** @param manualOnly avtopilot təyin etməsin, dispetçer əl ilə baxsın */
    public record Planned(OrderDto order, boolean manualOnly) { }

    public PendingAction {
        orders = orders == null ? List.of() : List.copyOf(orders);
    }
}
