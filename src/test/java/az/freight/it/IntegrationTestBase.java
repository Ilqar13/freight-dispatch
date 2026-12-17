package az.freight.it;

import az.freight.config.RateLimitInterceptor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bütün inteqrasiya testlərinin əsası: real PostgreSQL + PostGIS (Docker konteyneri), real Flyway miqrasiyaları,
 * təsadüfi portda işləyən tətbiq və HTTP sorğuları. Docker yoxdursa testlər atlanır (CI-da Docker var).
 *
 * Konteyner bir dəfə qalxır və bütün test sinifləri arasında paylaşılır (Spring konteksti də keşlənir).
 * Testlər bir-birinə mane olmasın deyə hər biri öz unikal məlumatını və öz coğrafi bölgəsini işlədir.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
public abstract class IntegrationTestBase {

    protected static final String ADMIN_EMAIL = "admin@freight.local";
    protected static final String ADMIN_PASSWORD = "TestAdmin123";

    protected static final String STAFF = "X-Staff-Token";
    protected static final String CUSTOMER = "X-Customer-Token";
    protected static final String DRIVER = "X-Driver-Token";

    private static PostgreSQLContainer<?> postgres;
    private static final AtomicInteger SEQ = new AtomicInteger(100);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        startDatabase();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    private static synchronized void startDatabase() {
        if (postgres == null) {
            postgres = new PostgreSQLContainer<>(DockerImageName.parse("postgis/postgis:16-3.4")
                    .asCompatibleSubstituteFor("postgres"))
                    .withDatabaseName("freight");
            postgres.start();   // JVM bitəndə Testcontainers (Ryuk) konteyneri silir
        }
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected ObjectMapper json;

    @Autowired
    private RateLimitInterceptor rateLimit;

    private String adminToken;

    @BeforeEach
    void resetRateLimit() {
        rateLimit.reset();
    }

    // ------------------------------------------------------------------ HTTP

    /** Cavab: HTTP status, JSON gövdə (ApiResponse) və başlıqlar. */
    protected record Resp(int status, JsonNode body, java.net.http.HttpHeaders headers) {
        JsonNode data() {
            return body.path("data");
        }
        long id() {
            return data().path("id").asLong();
        }
    }

    protected Resp call(String method, String path, Object body, String header, String token) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json");
            if (header != null && token != null) b.header(header, token);
            if (body == null) {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                b.header("Content-Type", "application/json");
                b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            }
            HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
            return new Resp(r.statusCode(), node, r.headers());
        } catch (Exception e) {
            throw new IllegalStateException(method + " " + path + " alınmadı", e);
        }
    }

    /** Fayl hissəsi (multipart). */
    protected record Part(String name, String fileName, String contentType, byte[] bytes) {
        static Part text(String name, String value) {
            return new Part(name, null, null, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** multipart/form-data POST (şəkil, səs, imza). */
    protected Resp multipart(String path, String header, String token, Part... parts) {
        try {
            String boundary = "----it" + System.nanoTime();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            for (Part p : parts) {
                StringBuilder h = new StringBuilder("--").append(boundary).append("\r\n")
                        .append("Content-Disposition: form-data; name=\"").append(p.name()).append('"');
                if (p.fileName() != null) h.append("; filename=\"").append(p.fileName()).append('"');
                h.append("\r\n");
                if (p.contentType() != null) h.append("Content-Type: ").append(p.contentType()).append("\r\n");
                h.append("\r\n");
                out.write(h.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.write(p.bytes());
                out.write("\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            out.write(("--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
            if (header != null && token != null) b.header(header, token);
            HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
            return new Resp(r.statusCode(), node, r.headers());
        } catch (Exception e) {
            throw new IllegalStateException("POST " + path + " alınmadı", e);
        }
    }

    /** Fayl endirmək: status, baytlar və Content-Type. */
    protected record Bytes(int status, byte[] body, String contentType) { }

    protected Bytes download(String path, String header, String token) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(20)).GET();
            if (header != null && token != null) b.header(header, token);
            HttpResponse<byte[]> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            return new Bytes(r.statusCode(), r.body(), r.headers().firstValue("Content-Type").orElse(""));
        } catch (Exception e) {
            throw new IllegalStateException("GET " + path + " alınmadı", e);
        }
    }

    /** Ən kiçik etibarlı PNG (1x1). */
    protected static byte[] png() {
        return java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
    }

    /** 16 kHz, 16-bit mono WAV: seconds saniyəlik sinus. */
    protected static byte[] wav(double seconds) {
        int rate = 16000;
        int frames = (int) (rate * seconds);
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + frames * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(36 + frames * 2)
                .put("WAVE".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .put("fmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(frames * 2);
        for (int i = 0; i < frames; i++) {
            b.putShort((short) (Math.sin(i / 10.0) * 8000 * (i < frames / 2 ? 1 : 0.3)));
        }
        return b.array();
    }

    protected Resp get(String path, String header, String token) {
        return call("GET", path, null, header, token);
    }

    protected Resp post(String path, Object body, String header, String token) {
        return call("POST", path, body, header, token);
    }

    protected Resp put(String path, Object body, String header, String token) {
        return call("PUT", path, body, header, token);
    }

    /** 2xx gözlənilir; deyilsə server cavabı xəta mesajına düşür (CI logunda səbəb görünsün). */
    protected Resp ok(Resp r) {
        assertThat(r.status()).as("HTTP status, cavab: %s", r.body()).isBetween(200, 299);
        return r;
    }

    protected ObjectNode obj() {
        return json.createObjectNode();
    }

    protected static int next() {
        return SEQ.incrementAndGet();
    }

    // ------------------------------------------------------------------ giriş

    protected String adminToken() {
        if (adminToken == null) adminToken = staffLogin(ADMIN_EMAIL, ADMIN_PASSWORD);
        return adminToken;
    }

    protected String staffLogin(String email, String password) {
        return ok(post("/api/staff/login", obj().put("email", email).put("password", password), null, null))
                .data().path("token").asText();
    }

    protected String customerLogin(String email, String password) {
        return ok(post("/api/customer/login", obj().put("email", email).put("password", password), null, null))
                .data().path("token").asText();
    }

    protected String driverLogin(String email, String pin) {
        return ok(post("/api/driver/login", obj().put("email", email).put("pin", pin), null, null))
                .data().path("token").asText();
    }

    /** Təsdiqlənmiş (ACTIVE) yeni müştəri və onun tokeni. */
    protected String activeCustomer() {
        int n = next();
        long id = ok(post("/api/customer/register", obj().put("customerType", "INDIVIDUAL").put("name", "Müştəri " + n)
                .put("contactName", "Əlaqə " + n).put("email", "cust" + n + "@it.local")
                .put("phone", String.format("+99470%07d", n)).put("password", "Musteri123"), null, null)).id();
        ObjectNode c = (ObjectNode) ok(get("/api/customers/" + id, STAFF, adminToken())).data().deepCopy();
        c.put("status", "ACTIVE");
        ok(put("/api/customers/" + id, c, STAFF, adminToken()));
        return customerLogin("cust" + n + "@it.local", "Musteri123");
    }

    /** Admin yeni işçi yaradır və onun tokenini qaytarır. */
    protected String newStaff(String role) {
        int n = next();
        String email = "staff" + n + "@it.local";
        ok(post("/api/staff/users", obj().put("fullName", "Test " + role + " " + n).put("email", email)
                .put("role", role).put("password", "Staff" + n + "pass"), STAFF, adminToken()));
        return staffLogin(email, "Staff" + n + "pass");
    }

    // ------------------------------------------------------------------ test məlumatı

    /** Tentli maşın: sənədləri qüvvədə, GPS mövqeyi indi yenilənmiş. */
    protected long newTruck(double lat, double lon) {
        int n = next();
        LocalDate year = LocalDate.now().plusYears(1);
        ObjectNode t = obj().put("plate", "99-IT-" + n).put("type", "TENT")
                .put("capacityTons", 20).put("costPerKm", 1.5).put("lat", lat).put("lon", lon)
                .put("insuranceExpiry", year.toString()).put("techInspectionExpiry", year.toString());
        long id = ok(post("/api/truck", t, STAFF, adminToken())).id();
        ok(put("/api/truck/" + id + "/position", obj().put("lat", lat).put("lon", lon), STAFF, adminToken()));
        return id;
    }

    /** Maşına bağlı sürücü. Qaytarır: giriş e-poçtu (PİN həmişə 654321). */
    protected String newDriver(long truckId) {
        int n = next();
        String email = "driver" + n + "@it.local";
        ObjectNode d = obj().put("fullName", "Test Sürücü " + n)
                .put("nationalId", String.format("IT%05d", n))
                .put("birthDate", "1985-05-10")
                .put("licenseNumber", String.format("LIC%06d", n))
                .put("licenseCategories", "C,CE")
                .put("licenseExpiry", LocalDate.now().plusYears(3).toString())
                .put("experienceYears", 10)
                .put("email", email)
                .put("phone", String.format("+99455%07d", n))
                .put("pin", "654321")
                .put("truckId", truckId);
        ok(post("/api/drivers", d, STAFF, adminToken()));
        return email;
    }

    /** Quru yük sifarişi: yükləmə nöqtəsi (pLat, pLon), çatdırılma (dLat, dLon). */
    protected ObjectNode orderBody(double pLat, double pLon, double dLat, double dLon) {
        return obj().put("customerName", "IT Test MMC")
                .put("pickupAddress", "Test anbarı").put("pickupLat", pLat).put("pickupLon", pLon)
                .put("destAddress", "Test ünvanı").put("lat", dLat).put("lon", dLon)
                .put("cargoType", "DRY_GOODS").put("tons", 5);
    }

    protected long newOrder(double pLat, double pLon, double dLat, double dLon) {
        return ok(post("/api/order", orderBody(pLat, pLon, dLat, dLon), STAFF, adminToken())).id();
    }

    protected String orderStatus(long orderId) {
        return ok(get("/api/order/" + orderId, STAFF, adminToken())).data().path("status").asText();
    }

    protected String truckStatus(long truckId) {
        return ok(get("/api/truck/" + truckId, STAFF, adminToken())).data().path("status").asText();
    }

    // ------------------------------------------------------------------ bildirişlər

    /**
     * Bildirişlər commit-dən sonra asinxron yazılır: şərt ödənənə qədər qısa fasilələrlə yoxlayırıq (ən çox 10 s).
     * scope: staff | customer | driver.
     */
    protected JsonNode awaitNotification(String scope, String header, String token, Predicate<JsonNode> match) {
        long until = System.currentTimeMillis() + 10_000;
        while (true) {
            JsonNode items = ok(get("/api/" + scope + "/notifications", header, token)).data().path("items");
            for (JsonNode n : items) {
                if (match.test(n)) return n;
            }
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("Gözlənilən bildiriş gəlmədi (" + scope + "): " + items);
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    protected static Predicate<JsonNode> kindForOrder(String kind, long orderId) {
        return n -> kind.equals(n.path("kind").asText()) && n.path("orderId").asLong() == orderId;
    }
}
