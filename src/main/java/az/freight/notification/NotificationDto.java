package az.freight.notification;

import java.time.Instant;

/**
 * @param rating müştərinin "Çatdırıldı" bildirişində: verdiyi qiymət (ulduz və şərh); qiymətləndirməyibsə null
 */
public record NotificationDto(Long id, Long orderId, String orderNo, String kind, String title, String body, Instant createdAt,
                              Rating rating) {

    public record Rating(int stars, String comment) { }

    public NotificationDto(Long id, Long orderId, String orderNo, String kind, String title, String body, Instant createdAt) {
        this(id, orderId, orderNo, kind, title, body, createdAt, null);
    }
}
