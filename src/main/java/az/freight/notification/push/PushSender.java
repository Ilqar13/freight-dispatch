package az.freight.notification.push;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.Aps;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import com.google.firebase.messaging.WebpushConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Firebase-ə göndərmə. Format platformaya görə:
 * <ul>
 *   <li><b>WEB</b> — yalnız data: bildirişi brauzerdəki service worker (public/push-sw.js) göstərir;
 *       tətbiq ekranda açıqdırsa göstərmir (orada SSE ilə gəlir).</li>
 *   <li><b>ANDROID / IOS</b> — notification + data: tətbiq fonda və ya bağlı olanda sistem özü göstərir;
 *       tətbiq açıqdırsa Flutter onMessage-də alır (flutter_local_notifications ilə göstərir). data — hansı ekran açılsın.</li>
 * </ul>
 */
@Component
public class PushSender {

    private static final Logger log = LoggerFactory.getLogger(PushSender.class);
    private static final int BATCH = 500;   // FCM-in bir sorğuda limiti
    private static final long TTL_MS = 86_400_000L;   // cihaz 1 gün oflayn olsa, qoşulanda çatsın

    private final ObjectProvider<FirebaseMessaging> messaging;
    private final String androidChannel;

    public PushSender(ObjectProvider<FirebaseMessaging> messaging,
                      @Value("${push.android-channel-id:freight_orders}") String androidChannel) {
        this.messaging = messaging;
        this.androidChannel = androidChannel;
    }

    public boolean enabled() {
        return messaging.getIfAvailable() != null;
    }

    /**
     * Göndərir və artıq etibarsız olan (tətbiq silinib, token köhnəlib) tokenləri qaytarır — onlar bazadan silinməlidir.
     * data-da "title" və "body" olmalıdır (mobil bildirişin mətni).
     */
    public List<String> send(List<PushTokenStore.Device> devices, Map<String, String> data) {
        FirebaseMessaging fm = messaging.getIfAvailable();
        List<String> invalid = new ArrayList<>();
        if (fm == null || devices.isEmpty()) return invalid;

        for (int from = 0; from < devices.size(); from += BATCH) {
            List<PushTokenStore.Device> chunk = devices.subList(from, Math.min(from + BATCH, devices.size()));
            List<Message> messages = new ArrayList<>(chunk.size());
            for (PushTokenStore.Device d : chunk) messages.add(build(d, data));
            try {
                BatchResponse res = fm.sendEach(messages);
                List<SendResponse> list = res.getResponses();
                for (int i = 0; i < list.size(); i++) {
                    SendResponse r = list.get(i);
                    if (r.isSuccessful()) continue;
                    FirebaseMessagingException ex = r.getException();
                    MessagingErrorCode code = ex == null ? null : ex.getMessagingErrorCode();
                    if (code == MessagingErrorCode.UNREGISTERED || code == MessagingErrorCode.INVALID_ARGUMENT
                            || code == MessagingErrorCode.SENDER_ID_MISMATCH) {
                        invalid.add(chunk.get(i).token());
                    } else {
                        log.warn("Push göndərilmədi ({}): {}", chunk.get(i).platform(), ex == null ? "naməlum xəta" : ex.getMessage());
                    }
                }
            } catch (FirebaseMessagingException ex) {
                log.warn("Firebase-ə sorğu alınmadı: {}", ex.getMessage());
            }
        }
        return invalid;
    }

    private Message build(PushTokenStore.Device d, Map<String, String> data) {
        Message.Builder b = Message.builder().setToken(d.token()).putAllData(data);
        String title = data.getOrDefault("title", "Freight Dispatch");
        String body = data.getOrDefault("body", "");
        String tag = "n-" + data.getOrDefault("id", "");
        switch (d.platform()) {
            case WEB -> b.setWebpushConfig(WebpushConfig.builder()
                    .putHeader("Urgency", "high")
                    .putHeader("TTL", String.valueOf(TTL_MS / 1000))
                    .build());
            case ANDROID -> b
                    .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                    .setAndroidConfig(AndroidConfig.builder()
                            .setPriority(AndroidConfig.Priority.HIGH)   // yuxu rejimində də dərhal
                            .setTtl(TTL_MS)
                            .setNotification(AndroidNotification.builder()
                                    .setChannelId(androidChannel)   // tətbiqdə eyni ID ilə kanal yaradılmalıdır
                                    .setTag(tag)                      // eyni bildiriş təkrar gəlsə, köhnəsini əvəz edir
                                    .setSound("default")
                                    .setClickAction("FLUTTER_NOTIFICATION_CLICK")
                                    .build())
                            .build());
            case IOS -> b
                    .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                    .setApnsConfig(ApnsConfig.builder()
                            .putHeader("apns-priority", "10")
                            .setAps(Aps.builder().setSound("default").setThreadId("orders").build())
                            .build());
        }
        return b.build();
    }
}
