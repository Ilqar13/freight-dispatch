package az.freight.it;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Canlı yeniləmə: bir tərəfdə dəyişiklik → digər tərəfin açıq SSE axınına "change" hadisəsi düşür.
 */
class LiveFeedIntegrationTest extends IntegrationTestBase {

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private CompletableFuture<?> open;

    @AfterEach
    void close() {
        if (open != null) open.cancel(true);
    }

    /** Axını açır və gələn sətirləri növbəyə yığır; "ready" gələnə qədər gözləyir. */
    private BlockingQueue<String> stream(String scope, String header, String token) throws Exception {
        BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/" + scope + "/notifications/stream"))
                .header(header, token)
                .header("Accept", "text/event-stream")
                .build();
        CompletableFuture<HttpResponse<Stream<String>>> f = client.sendAsync(req, HttpResponse.BodyHandlers.ofLines());
        open = f;
        Thread reader = new Thread(() -> {
            try {
                f.get().body().forEach(lines::add);
            } catch (Exception ignored) {
                // test bitdi, bağlantı kəsildi
            }
        }, "sse-test-reader");
        reader.setDaemon(true);
        reader.start();
        assertThat(await(lines, l -> l.contains("ok"), 10)).as("axın açılmadı").isNotNull();
        return lines;
    }

    private static String await(BlockingQueue<String> lines, Predicate<String> match, int seconds) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < until) {
            String l = lines.poll(200, TimeUnit.MILLISECONDS);
            if (l != null && match.test(l)) return l;
        }
        return null;
    }

    @Test
    @DisplayName("Dispetçer: yeni maşın dərhal açıq ekranlara düşür")
    void staffSeesNewTruck() throws Exception {
        BlockingQueue<String> lines = stream("staff", STAFF, adminToken());
        long truck = newTruck(40.10, 46.10);

        String line = await(lines, l -> l.contains("\"entity\":\"TRUCK\"") && l.contains("\"id\":" + truck + ","), 10);
        assertThat(line).as("TRUCK change hadisəsi gəlmədi").isNotNull();
    }

    @Test
    @DisplayName("Sürücü: maşınına sifariş təyin olunanda öz ekranında dərhal görünür")
    void driverSeesAssignment() throws Exception {
        long truck = newTruck(40.20, 46.20);
        String driver = driverLogin(newDriver(truck), "654321");
        long order = newOrder(40.21, 46.21, 40.60, 46.60);

        BlockingQueue<String> lines = stream("driver", DRIVER, driver);
        ok(post("/api/order/" + order + "/assign", obj().put("truckId", truck), STAFF, adminToken()));

        String line = await(lines, l -> l.contains("\"entity\":\"ASSIGNMENT\"") && l.contains("\"orderId\":" + order + ","), 10);
        assertThat(line).as("ASSIGNMENT change hadisəsi gəlmədi").isNotNull();
        assertThat(line).as("brauzerə şəxsi məlumat getməməlidir").doesNotContain("customerId").doesNotContain("driverId");
    }
}
