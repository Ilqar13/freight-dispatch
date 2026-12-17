package az.freight.notification.push;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.notification.NotificationDto;
import az.freight.notification.RecipientType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import az.freight.exception.ApiException;

/** Tokenlərin qeydiyyatı və bildirişin telefona çatdırılması. */
@Service
@RequiredArgsConstructor
public class PushService {

    private static final Logger log = LoggerFactory.getLogger(PushService.class);
    /** Bir istifadəçinin ən çox neçə cihazı (köhnələr cron ilə silinir; sui-istifadəyə qarşı limit). */
    private static final int MAX_DEVICES = 10;

    private final PushTokenStore store;
    private final PushSender sender;
    private final PushProperties props;

    /** Frontend üçün: push aktivdirmi və Firebase veb konfiqurasiyası (açıq məlumat). */
    public PushConfigDto config(RecipientType type, long recipientId) {
        boolean on = sender.enabled() && !props.vapidKey().isBlank() && !props.apiKey().isBlank();
        if (!on) return PushConfigDto.disabled();
        return new PushConfigDto(true, props.apiKey(), props.projectId() + ".firebaseapp.com", props.projectId(),
                props.senderId(), props.appId(), props.vapidKey(), store.countFor(type, recipientId));
    }

    public void register(RecipientType type, long recipientId, String token, String platform, String deviceId, String userAgent) {
        String t = clean(token);
        PushPlatform p = PushPlatform.parse(platform);
        String device = deviceId == null || deviceId.isBlank() ? null : deviceId.trim();
        if (device != null && device.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "deviceId: ən çox 200 simvol");
        }
        if (store.countFor(type, recipientId) >= MAX_DEVICES && !store.tokensFor(type, recipientId).contains(t) && device == null) {
            throw new ApiException(HttpStatus.CONFLICT, "Çox cihaz qeydiyyatdadır. Köhnə cihazlarda çıxış edin");
        }
        String ua = userAgent == null ? null : userAgent.substring(0, Math.min(userAgent.length(), 300));
        store.save(t, type, recipientId, p, device, ua);
    }

    public void unregister(RecipientType type, long recipientId, String token) {
        store.delete(clean(token), type, recipientId);
    }

    /** NotificationService çağırır (artıq ayrıca axındadır). Xəta bildirişin özünü pozmur. */
    public void notify(RecipientType type, Long recipientId, NotificationDto n) {
        if (!sender.enabled()) return;
        try {
            List<PushTokenStore.Device> devices = type == RecipientType.STAFF
                    ? store.staffDevices()
                    : store.activeDevicesFor(type, recipientId);
            if (devices.isEmpty()) return;
            List<String> invalid = sender.send(devices, data(type, n));
            if (!invalid.isEmpty()) {
                store.deleteTokens(invalid);
                log.info("{} etibarsız push tokeni silindi", invalid.size());
            }
        } catch (RuntimeException ex) {
            log.warn("Push göndərilmədi (bildiriş #{}): {}", n.id(), ex.getMessage());
        }
    }

    /**
     * Push-un data hissəsi (veb service worker və mobil tətbiq oxuyur). Bütün dəyərlər mətndir (FCM tələbi).
     * type/kind — hadisə növü; screen — mobil tətbiqdə açılacaq ekran; url — vebdə açılacaq səhifə.
     */
    static Map<String, String> data(RecipientType type, NotificationDto n) {
        Map<String, String> d = new HashMap<>();
        d.put("id", String.valueOf(n.id()));
        d.put("kind", n.kind());
        d.put("type", n.kind());
        d.put("title", n.title());
        d.put("body", n.body() == null ? "" : n.body());
        d.put("scope", type.name().toLowerCase(java.util.Locale.ROOT));
        if (n.orderId() != null) d.put("orderId", String.valueOf(n.orderId()));
        if (n.orderNo() != null) d.put("orderNo", n.orderNo());
        boolean order = n.orderId() != null;
        d.put("screen", switch (type) {
            case STAFF, DRIVER -> order ? "order_details" : "notifications";
            case CUSTOMER -> order ? "order_details" : "notifications";
        });
        d.put("url", switch (type) {
            case STAFF, DRIVER -> order ? "/orders/" + n.orderId() : "/";
            case CUSTOMER -> "/portal";
        });
        return d;
    }

    private static String clean(String token) {
        if (token == null || token.isBlank() || token.length() > 512) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "token: yanlış push tokeni");
        }
        return token.trim();
    }

    @SchedulerLock(name = "push-tokens-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 40 3 * * *")
    public void purge() {
        int n = store.purgeStale(props.staleDays());
        if (n > 0) log.info("{} köhnə push tokeni silindi", n);
    }
}
