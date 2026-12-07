package az.freight.notification;

import java.time.Instant;

public record NotificationDto(Long id, Long orderId, String orderNo, String kind, String title, String body, Instant createdAt) {}
