package az.freight.notification;

import java.util.List;

/** Son bildirişlər + oxunmamışların sayı (zəng ikonundakı rəqəm). */
public record NotificationListDto(List<NotificationDto> items, long unread, long seenId) {}
