package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** İkiqat sifariş, eyni anda redaktə, audit jurnalı, giriş sayğacı və GPS yoxlaması. */
class ConcurrencyAndAuditIntegrationTest extends IntegrationTestBase {

    private static final HttpClient RAW = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private long postOrder(String path, String header, String token, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header(header, token)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(orderBody(40.41, 49.86, 40.61, 49.96))));
        if (key != null) b.header("Idempotency-Key", key);
        HttpResponse<String> r = RAW.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return json.readTree(r.body()).path("data").path("id").asLong();
    }

    private String activeCustomer(String password) {
        int n = next();
        ObjectNode c = obj().put("customerType", "INDIVIDUAL").put("name", "Conc " + n).put("contactName", "Əlaqə " + n)
                .put("email", "conc" + n + "@it.local").put("phone", String.format("+99470%07d", n)).put("password", password);
        ok(post("/api/customers", c, STAFF, adminToken()));
        return "conc" + n + "@it.local";
    }

    @Test
    @DisplayName("Eyni Idempotency-Key ilə iki sorğu — bir sifariş; paralel də")
    void idempotentOrderCreation() throws Exception {
        String token = customerLogin(activeCustomer("Musteri123"), "Musteri123");
        String key = UUID.randomUUID().toString();
        long first = postOrder("/api/customer/orders", CUSTOMER, token, key);
        long again = postOrder("/api/customer/orders", CUSTOMER, token, key);
        assertThat(again).isEqualTo(first);
        assertThat(postOrder("/api/customer/orders", CUSTOMER, token, UUID.randomUUID().toString())).isNotEqualTo(first);

        // Paralel: 4 sorğu eyni açarla — hamısı eyni sifarişi qaytarır
        String parallelKey = UUID.randomUUID().toString();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Long>> fs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                fs.add(pool.submit(() -> postOrder("/api/order", STAFF, adminToken(), parallelKey)));
            }
            long id = fs.get(0).get();
            for (Future<Long> f : fs) assertThat(f.get()).isEqualTo(id);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    @DisplayName("Köhnə versiya ilə redaktə 409 alır, dəyişiklik itmir; audit jurnalına düşür")
    void staleEditIsRejectedAndAudited() {
        long truck = newTruck(40.40, 49.80);
        JsonNode t = ok(get("/api/truck/" + truck, STAFF, adminToken())).data();
        long v = t.path("version").asLong();

        ObjectNode first = ((ObjectNode) t.deepCopy()).put("notes", "Aynurun qeydi");
        JsonNode saved = ok(put("/api/truck/" + truck, first, STAFF, adminToken())).data();
        assertThat(saved.path("version").asLong()).isGreaterThan(v);

        ObjectNode stale = ((ObjectNode) t.deepCopy()).put("notes", "Rəşadın köhnə formadan qeydi");
        Resp conflict = put("/api/truck/" + truck, stale, STAFF, adminToken());
        assertThat(conflict.status()).isEqualTo(409);
        assertThat(ok(get("/api/truck/" + truck, STAFF, adminToken())).data().path("notes").asText()).isEqualTo("Aynurun qeydi");

        // GPS versiyanı artırmır: açıq forma GPS-dən sonra da yaddaşa verilir
        JsonNode fresh = ok(get("/api/truck/" + truck, STAFF, adminToken())).data();
        ok(put("/api/truck/" + truck + "/position", obj().put("lat", 40.41).put("lon", 49.81), STAFF, adminToken()));
        ok(put("/api/truck/" + truck, ((ObjectNode) fresh.deepCopy()).put("notes", "GPS-dən sonra"), STAFF, adminToken()));

        JsonNode log = ok(get("/api/audit?entityType=TRUCK&entityId=" + truck, STAFF, adminToken())).data();
        boolean notesChange = false;
        for (JsonNode e : log) {
            if ("UPDATE".equals(e.path("action").asText()) && e.path("changes").has("notes")) notesChange = true;
            assertThat(e.path("changes").has("lat")).as("GPS jurnala yazılmır").isFalse();
        }
        assertThat(notesChange).isTrue();
        assertThat(log.get(0).path("actor").asText()).contains("@");
    }

    @Test
    @DisplayName("Audit jurnalı yalnız adminlər üçündür")
    void auditIsAdminOnly() {
        assertThat(get("/api/audit", STAFF, newStaff("DISPATCHER")).status()).isEqualTo(403);
        assertThat(get("/api/audit", STAFF, newStaff("EDITOR")).status()).isEqualTo(403);
        assertThat(get("/api/audit", STAFF, newStaff("ADMIN")).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("Eyni anda 5 səhv parol: hamısı sayılır, hesab bağlanır")
    void parallelWrongPasswordsLockTheAccount() throws Exception {
        String email = activeCustomer("Musteri123");
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<Integer>> attempts = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                attempts.add(() -> post("/api/customer/login", obj().put("email", email).put("password", "Sehv12345"), null, null).status());
            }
            for (Future<Integer> f : pool.invokeAll(attempts)) assertThat(f.get()).isEqualTo(401);
        } finally {
            pool.shutdown();
        }
        assertThat(post("/api/customer/login", obj().put("email", email).put("password", "Musteri123"), null, null).status())
                .as("5 səhvdən sonra düzgün parol da bloklanır").isEqualTo(429);
    }

    @Test
    @DisplayName("GPS: real olmayan sıçrayış rədd olunur və jurnala yazılır")
    void impossibleGpsJumpIsRejected() throws Exception {
        long truck = newTruck(40.40, 49.85);
        String driver = driverLogin(newDriver(truck), "654321");
        ok(post("/api/driver/position", obj().put("lat", 40.40).put("lon", 49.85), DRIVER, driver));
        Thread.sleep(1100);   // saniyədə bir limitindən çıx
        ok(post("/api/driver/position", obj().put("lat", 39.21).put("lon", 45.41), DRIVER, driver));   // Naxçıvan

        JsonNode t = ok(get("/api/truck/" + truck, STAFF, adminToken())).data();
        assertThat(t.path("lat").asDouble()).isEqualTo(40.40);
        JsonNode log = ok(get("/api/audit?action=GPS_REJECTED&entityId=" + truck, STAFF, adminToken())).data();
        assertThat(log).isNotEmpty();
        assertThat(log.get(0).path("changes").path("speedKmh").asLong()).isGreaterThan(200);
    }
}
