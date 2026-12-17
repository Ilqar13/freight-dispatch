package az.freight.notification;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Comparator;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

/**
 * Canlı bildiriş kanalı (Server-Sent Events). Açıq brauzer səhifəsi /notifications/stream-ə qoşulur,
 * yeni bildiriş dərhal ora yazılır. Yaddaşdadır: bir neçə instansda Redis pub/sub lazımdır (docs/roadmap.md).
 *
 * <p>Yazma qaydası: hər bağlantının öz növbəsi var və eyni anda yalnız BİR axın ona yazır (bildiriş, canlı yeniləmə
 * və ping bir-birinə qarışmır). Yazılar ortaq kiçik hovuzda gedir: yavaş klient yalnız öz növbəsini saxlayır,
 * digərlərini və çağıran axını (məs. LiveFeed) dayandırmır. Növbəsi dolan klient bağlanır — brauzer yenidən
 * qoşulur və məlumatı REST-dən təzədən çəkir.
 */
@Component
public class NotificationHub {

    private static final Logger log = LoggerFactory.getLogger(NotificationHub.class);
    /** Bağlantı 30 dəqiqədən bir yenilənir; brauzer avtomatik yenidən qoşulur. */
    private static final long TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);
    /** Bir istifadəçi (və ya bütün dispetçerlər üçün ümumi kanal) üçün açıq bağlantı limiti: köhnəsi bağlanır. */
    static final int MAX_PER_USER = 5;
    static final int MAX_STAFF = 200;
    /** Göndərilməmiş hadisə limiti: bundan çox yığılsa klient yavaşdır və ya ölüdür. */
    static final int MAX_QUEUE = 100;

    private final Map<String, Set<Client>> channels = new ConcurrentHashMap<>();
    private final AtomicLong seq = new AtomicLong();
    private final ExecutorService writers;

    public NotificationHub() {
        AtomicInteger n = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(8, 8, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(10_000), r -> {
            Thread t = new Thread(r, "sse-writer-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        pool.allowCoreThreadTimeOut(true);
        this.writers = pool;
    }

    NotificationHub(ExecutorService writers) {
        this.writers = writers;
    }

    @PreDestroy
    void stop() {
        writers.shutdownNow();
    }

    static String key(RecipientType type, Long recipientId) {
        return type == RecipientType.STAFF ? "STAFF" : type.name() + ":" + recipientId;
    }

    public SseEmitter subscribe(RecipientType type, Long recipientId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        try {
            emitter.send(SseEmitter.event().name("ready").data("ok"));   // hələ heç kim yazmır: birbaşa
        } catch (IOException e) {
            emitter.completeWithError(e);
            return emitter;
        }
        register(key(type, recipientId), emitter);
        return emitter;
    }

    /** Bağlantını kanala əlavə edir; limit keçilirsə ən köhnə bağlantı bağlanır. */
    Client register(String key, SseEmitter emitter) {
        Client c = new Client(key, emitter, seq.incrementAndGet());
        Set<Client> set = channels.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
        set.add(c);
        emitter.onCompletion(() -> drop(c));
        emitter.onTimeout(() -> drop(c));
        emitter.onError(e -> drop(c));
        int limit = "STAFF".equals(key) ? MAX_STAFF : MAX_PER_USER;
        while (set.size() > limit) {
            set.stream().min(Comparator.comparingLong(Client::order)).ifPresent(oldest -> close(oldest, "bağlantı limiti"));
        }
        return c;
    }

    // ------------------------------------------------------------------ göndərmə (fanout)

    /**
     * Hadisə hansı instansa qoşulmuş brauzerə getməlidir? Tək instansda birbaşa {@link #deliver};
     * Redis rejimində bütün instanslara Pub/Sub ilə yayılır və hər instans öz bağlantılarına çatdırır.
     */
    public record HubMessage(String event, RecipientType type, Long recipientId, boolean toAll, String id, Object data) { }

    private volatile Consumer<HubMessage> fanout = this::deliver;

    /** Redis rejimi: mesaj öz instansımız da daxil hamıya Pub/Sub ilə gedir (ikiqat çatdırma olmur). */
    public void useFanout(Consumer<HubMessage> fanout) {
        this.fanout = fanout;
        this.distributed = true;
    }

    private volatile boolean distributed;

    /** Göndərməyə dəyərmi: başqa instanslarda da brauzer ola bilər (Redis rejimi) və ya burada bağlantı var. */
    public boolean hasListeners() {
        return distributed || connections() > 0;
    }

    public void publish(RecipientType type, Long recipientId, NotificationDto n) {
        fanout.accept(new HubMessage("notification", type, recipientId, false, String.valueOf(n.id()), n));
    }

    /** Bu instansa qoşulmuş bağlantılara çatdırır (Pub/Sub dinləyicisi də bunu çağırır). */
    public void deliver(HubMessage m) {
        if (m.toAll()) {
            String prefix = m.type().name() + ":";
            channels.forEach((k, set) -> {
                if (k.startsWith(prefix)) send(set, m);
            });
            return;
        }
        Set<Client> set = channels.get(key(m.type(), m.recipientId()));
        if (set != null) send(set, m);
    }

    private void send(Set<Client> set, HubMessage m) {
        for (Client c : set) {
            enqueue(c, () -> {
                SseEventBuilder e = SseEmitter.event().name(m.event());
                if (m.id() != null) e.id(m.id());
                return e.data(m.data(), MediaType.APPLICATION_JSON);
            });
        }
    }

    /**
     * Canlı yeniləmə siqnalı ("change" hadisəsi): məlumat yox, yalnız nəyin dəyişdiyi (növ + id).
     * Səhifə bunu alıb öz icazəsi ilə REST-dən təzə məlumatı çəkir. Bildiriş lentinə yazılmır.
     */
    public void publishChange(RecipientType type, Long recipientId, Object change) {
        fanout.accept(new HubMessage("change", type, recipientId, false, null, change));
    }

    /** Bu növün bütün qoşulmuş istifadəçilərinə (məs. yeni sifariş → bütün sürücülərin "boş sifarişlər" siyahısı). */
    public void publishChangeToAll(RecipientType type, Object change) {
        fanout.accept(new HubMessage("change", type, null, true, null, change));
    }

    /** 25 saniyədən bir boş sətir: proxy-lər bağlantını bağlamasın, ölü bağlantılar təmizlənsin. */
    @Scheduled(fixedDelay = 25, timeUnit = TimeUnit.SECONDS)
    void heartbeat() {
        channels.values().forEach(set -> set.forEach(c -> enqueue(c, () -> SseEmitter.event().comment("ping"))));
    }

    public int connections() {
        return channels.values().stream().mapToInt(Set::size).sum();
    }

    // ------------------------------------------------------------------ növbə

    private void enqueue(Client c, Supplier<SseEventBuilder> event) {
        if (c.closed) return;
        if (c.pending.incrementAndGet() > MAX_QUEUE) {
            close(c, "növbə doldu (yavaş klient)");
            return;
        }
        c.queue.add(event);
        schedule(c);
    }

    private void schedule(Client c) {
        if (!c.draining.compareAndSet(false, true)) return;   // artıq kimsə yazır
        try {
            writers.execute(() -> drain(c));
        } catch (RejectedExecutionException e) {
            c.draining.set(false);
            close(c, "yazı hovuzu dolu");
        }
    }

    private void drain(Client c) {
        try {
            Supplier<SseEventBuilder> next;
            while (!c.closed && (next = c.queue.poll()) != null) {
                c.pending.decrementAndGet();
                try {
                    c.emitter.send(next.get());
                } catch (IOException | IllegalStateException ex) {
                    // Brauzer bağlanıb: kanaldan sil. Səhifə yenidən açılanda özü qoşulur.
                    drop(c);
                    log.debug("SSE bağlantısı bağlanıb ({}), silindi", c.key);
                    return;
                }
            }
        } finally {
            c.draining.set(false);
            if (!c.closed && !c.queue.isEmpty()) schedule(c);   // bu arada yeni hadisə gəlib
        }
    }

    private void close(Client c, String why) {
        drop(c);
        log.debug("SSE bağlantısı bağlandı ({}): {}", c.key, why);
        try {
            c.emitter.complete();
        } catch (RuntimeException ignored) {
            // artıq bağlanıb
        }
    }

    private void drop(Client c) {
        c.closed = true;
        c.queue.clear();
        Set<Client> set = channels.get(c.key);
        if (set != null) set.remove(c);
    }

    static final class Client {
        final String key;
        final SseEmitter emitter;
        final long order;
        final Queue<Supplier<SseEventBuilder>> queue = new ConcurrentLinkedQueue<>();
        final AtomicInteger pending = new AtomicInteger();
        final AtomicBoolean draining = new AtomicBoolean();
        volatile boolean closed;

        Client(String key, SseEmitter emitter, long order) {
            this.key = key;
            this.emitter = emitter;
            this.order = order;
        }

        long order() {
            return order;
        }
    }
}
