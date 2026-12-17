package az.freight.notification;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.StaffUser;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Üç tətbiqin bildirişləri. Hər tətbiq öz tokeni ilə (interceptor-lar) yalnız öz bildirişlərini görür:
 * <pre>
 *  GET  /api/{staff|customer|driver}/notifications          son 30 + oxunmamış say
 *  POST /api/{staff|customer|driver}/notifications/seen     { "lastId": 123 } → hamısı oxundu
 *  GET  /api/{staff|customer|driver}/notifications/stream   canlı axın (text/event-stream)
 * </pre>
 * Dispetçer lenti ortaqdır (DISPATCHER, ADMIN, SUPER_ADMIN), oxunma isə hər işçidə ayrıdır.
 */
@RestController
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationStore store;
    private final NotificationHub hub;

    public record SeenRequest(@Min(0) long lastId) {}

    // ------------------------------------------------------------ dispetçer
    @GetMapping("/api/staff/notifications")
    public ResponseEntity<ApiResponse<NotificationListDto>> staff(@AuthenticationPrincipal StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(list(RecipientType.STAFF, null, me.getId())));
    }

    @PostMapping("/api/staff/notifications/seen")
    public ResponseEntity<ApiResponse<Void>> staffSeen(@AuthenticationPrincipal StaffUser me,
                                                       @RequestBody SeenRequest req) {
        store.markSeen(RecipientType.STAFF, me.getId(), req.lastId());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @GetMapping(value = "/api/staff/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter staffStream(@AuthenticationPrincipal StaffUser me) {
        return hub.subscribe(RecipientType.STAFF, null);
    }

    // ------------------------------------------------------------ müştəri
    @GetMapping("/api/customer/notifications")
    public ResponseEntity<ApiResponse<NotificationListDto>> customer(@AuthenticationPrincipal Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(list(RecipientType.CUSTOMER, c.getId(), c.getId())));
    }

    @PostMapping("/api/customer/notifications/seen")
    public ResponseEntity<ApiResponse<Void>> customerSeen(@AuthenticationPrincipal Customer c,
                                                          @RequestBody SeenRequest req) {
        store.markSeen(RecipientType.CUSTOMER, c.getId(), req.lastId());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @GetMapping(value = "/api/customer/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter customerStream(@AuthenticationPrincipal Customer c) {
        return hub.subscribe(RecipientType.CUSTOMER, c.getId());
    }

    // ------------------------------------------------------------ sürücü
    @GetMapping("/api/driver/notifications")
    public ResponseEntity<ApiResponse<NotificationListDto>> driver(@AuthenticationPrincipal Driver d) {
        return ResponseEntity.ok(ApiResponse.ok(list(RecipientType.DRIVER, d.getId(), d.getId())));
    }

    @PostMapping("/api/driver/notifications/seen")
    public ResponseEntity<ApiResponse<Void>> driverSeen(@AuthenticationPrincipal Driver d,
                                                        @RequestBody SeenRequest req) {
        store.markSeen(RecipientType.DRIVER, d.getId(), req.lastId());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @GetMapping(value = "/api/driver/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter driverStream(@AuthenticationPrincipal Driver d) {
        return hub.subscribe(RecipientType.DRIVER, d.getId());
    }

    private NotificationListDto list(RecipientType type, Long recipientId, Long userId) {
        long seen = store.seenId(type, userId);
        return new NotificationListDto(store.latest(type, recipientId), store.unread(type, recipientId, seen), seen);
    }

    // ------------------------------------------------------------ yalnız oxunmamış say (mobil nişan, ikon üstündəki rəqəm)
    public record UnreadDto(long unread) {}

    @GetMapping("/api/staff/notifications/unread-count")
    public ResponseEntity<ApiResponse<UnreadDto>> staffUnread(@AuthenticationPrincipal StaffUser me) {
        long seen = store.seenId(RecipientType.STAFF, me.getId());
        return ResponseEntity.ok(ApiResponse.ok(new UnreadDto(store.unread(RecipientType.STAFF, null, seen))));
    }

    @GetMapping("/api/customer/notifications/unread-count")
    public ResponseEntity<ApiResponse<UnreadDto>> customerUnread(@AuthenticationPrincipal Customer c) {
        long seen = store.seenId(RecipientType.CUSTOMER, c.getId());
        return ResponseEntity.ok(ApiResponse.ok(new UnreadDto(store.unread(RecipientType.CUSTOMER, c.getId(), seen))));
    }

    @GetMapping("/api/driver/notifications/unread-count")
    public ResponseEntity<ApiResponse<UnreadDto>> driverUnread(@AuthenticationPrincipal Driver d) {
        long seen = store.seenId(RecipientType.DRIVER, d.getId());
        return ResponseEntity.ok(ApiResponse.ok(new UnreadDto(store.unread(RecipientType.DRIVER, d.getId(), seen))));
    }
}
