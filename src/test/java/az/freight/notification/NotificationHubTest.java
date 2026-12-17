package az.freight.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE yazıları: bir bağlantıya eyni anda bir axın yazır, yavaş klient başqalarını saxlamır, limitlər işləyir. */
class NotificationHubTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final NotificationHub hub = new NotificationHub(pool);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** Göndərişləri sayır; eyni anda iki yazı olsa qeyd edir. */
    static class CountingEmitter extends SseEmitter {
        final AtomicInteger sent = new AtomicInteger();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicBoolean overlapped = new AtomicBoolean();
        final CountDownLatch block;
        volatile boolean completed;

        CountingEmitter(CountDownLatch block) {
            this.block = block;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (inFlight.incrementAndGet() > 1) overlapped.set(true);
            try {
                if (block != null) block.await(5, TimeUnit.SECONDS);
                Thread.sleep(1);
                sent.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        }

        @Override
        public void complete() {
            completed = true;
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier cond) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!cond.getAsBoolean() && System.nanoTime() < until) Thread.sleep(10);
    }

    @Test
    void writesToOneConnectionNeverOverlap() throws Exception {
        CountingEmitter e = new CountingEmitter(null);
        hub.register(NotificationHub.key(RecipientType.STAFF, null), e);
        Thread[] threads = new Thread[3];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 30; i++) hub.publishChange(RecipientType.STAFF, null, "x");
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join();
        hub.heartbeat();
        waitFor(() -> e.sent.get() == 91);
        assertThat(e.sent.get()).isEqualTo(91);
        assertThat(e.overlapped.get()).as("eyni bağlantıya paralel yazı").isFalse();
    }

    @Test
    void slowClientDoesNotBlockOthersAndIsDroppedWhenQueueFills() throws Exception {
        CountDownLatch stuck = new CountDownLatch(1);
        CountingEmitter slow = new CountingEmitter(stuck);
        CountingEmitter fast = new CountingEmitter(null);
        hub.register(NotificationHub.key(RecipientType.DRIVER, 1L), slow);
        hub.register(NotificationHub.key(RecipientType.DRIVER, 2L), fast);

        // Hadisələri 10-luq dəstələrlə göndəririk və sağlam klientin çatdırmasını gözləyirik: onun növbəsi heç vaxt
        // dolmur, yavaş klientin növbəsi isə yığılır (bir anda 100+ hadisə sağlam klienti də haqlı olaraq bağlayardı)
        int total = NotificationHub.MAX_QUEUE + 10;
        for (int i = 1; i <= total; i++) {
            hub.publishChangeToAll(RecipientType.DRIVER, "x");
            if (i % 10 == 0) {
                int sent = i;
                waitFor(() -> fast.sent.get() >= sent || fast.completed);
            }
        }
        waitFor(() -> fast.sent.get() == total);
        assertThat(fast.completed).as("sağlam klient bağlanmamalıdır").isFalse();
        assertThat(fast.sent.get()).as("yavaş klient sağlam klienti saxlamamalıdır").isEqualTo(total);
        assertThat(slow.completed).as("növbəsi dolan klient bağlanmalıdır").isTrue();
        stuck.countDown();
        assertThat(hub.connections()).isEqualTo(1);
    }

    @Test
    void oldestConnectionIsClosedOverPerUserLimit() {
        CountingEmitter first = new CountingEmitter(null);
        hub.register(NotificationHub.key(RecipientType.CUSTOMER, 7L), first);
        for (int i = 0; i < NotificationHub.MAX_PER_USER; i++) {
            hub.register(NotificationHub.key(RecipientType.CUSTOMER, 7L), new CountingEmitter(null));
        }
        assertThat(first.completed).isTrue();
        assertThat(hub.connections()).isEqualTo(NotificationHub.MAX_PER_USER);
    }
}
