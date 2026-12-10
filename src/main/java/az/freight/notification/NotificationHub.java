package az.freight.notification;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Canlı bildiriş kanalı (Server-Sent Events). Açıq brauzer səhifəsi /notifications/stream-ə qoşulur,
 * yeni bildiriş dərhal ora yazılır. Yaddaşdadır: bir neçə instansda Redis pub/sub lazımdır (docs/roadmap.md).
 */
@Component
public class NotificationHub {

    private static final Logger log = LoggerFactory.getLogger(NotificationHub.class);
    /** Bağlantı 30 dəqiqədən bir yenilənir; brauzer avtomatik yenidən qoşulur. */
    private static final long TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);

    private final Map<String, Set<SseEmitter>> channels = new ConcurrentHashMap<>();

    static String key(RecipientType type, Long recipientId) {
        return type == RecipientType.STAFF ? "STAFF" : type.name() + ":" + recipientId;
    }

    public SseEmitter subscribe(RecipientType type, Long recipientId) {
        String key = key(type, recipientId);
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        channels.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable remove = () -> {
            Set<SseEmitter> set = channels.get(key);
            if (set != null) set.remove(emitter);
        };
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data("ok"));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    public void publish(RecipientType type, Long recipientId, NotificationDto n) {
        Set<SseEmitter> set = channels.get(key(type, recipientId));
        if (set == null || set.isEmpty()) return;
        for (SseEmitter e : set) {
            try {
                e.send(SseEmitter.event().name("notification").id(String.valueOf(n.id())).data(n, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                // Brauzer bağlanıb: bu kanalı sil. Səhifə yenidən açılanda özü qoşulur.
                set.remove(e);
                log.debug("SSE bağlantısı bağlanıb ({}), silindi", key(type, recipientId));
            }
        }
    }

    /**
     * Canlı yeniləmə siqnalı ("change" hadisəsi): məlumat yox, yalnız nəyin dəyişdiyi (növ + id).
     * Səhifə bunu alıb öz icazəsi ilə REST-dən təzə məlumatı çəkir. Bildiriş lentinə yazılmır.
     */
    public void publishChange(RecipientType type, Long recipientId, Object change) {
        Set<SseEmitter> set = channels.get(key(type, recipientId));
        if (set != null) sendChange(set, change);
    }

    /** Bu növün bütün qoşulmuş istifadəçilərinə (məs. yeni sifariş → bütün sürücülərin "boş sifarişlər" siyahısı). */
    public void publishChangeToAll(RecipientType type, Object change) {
        String prefix = type.name() + ":";
        channels.forEach((k, set) -> {
            if (k.startsWith(prefix)) sendChange(set, change);
        });
    }

    private void sendChange(Set<SseEmitter> set, Object change) {
        for (SseEmitter e : set) {
            try {
                e.send(SseEmitter.event().name("change").data(change, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                set.remove(e);
            }
        }
    }

    /** 25 saniyədən bir boş sətir: proxy-lər bağlantını bağlamasın, ölü bağlantılar təmizlənsin. */
    @Scheduled(fixedDelay = 25, timeUnit = TimeUnit.SECONDS)
    void heartbeat() {
        channels.values().forEach(set -> set.removeIf(e -> {
            try {
                e.send(SseEmitter.event().comment("ping"));
                return false;
            } catch (IOException | IllegalStateException ex) {
                return true;
            }
        }));
    }

    public int connections() {
        return channels.values().stream().mapToInt(Set::size).sum();
    }
}
