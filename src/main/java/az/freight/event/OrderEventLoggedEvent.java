package az.freight.event;

import az.freight.enums.OrderEventType;

/** Sifariş tarixçəsinə yazılan hər hadisə (OrderEventService). Bildirişlər buradan yaranır. */
public record OrderEventLoggedEvent(Long eventId, Long orderId, OrderEventType type, String message, String actor) {}
