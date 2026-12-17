package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spring Security zəncirləri: realm izolyasiyası, rollar, JSON xətalar, başlıqlar, CORS, SSE, actuator. */
class SecurityIntegrationTest extends IntegrationTestBase {

    private static final HttpClient RAW = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private HttpResponse<String> raw(String method, String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody());
        headers.forEach(b::header);
        return RAW.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String newCustomerToken() {
        int n = next();
        ObjectNode c = obj().put("customerType", "INDIVIDUAL").put("name", "Sec Müştəri " + n)
                .put("contactName", "Əlaqə " + n).put("email", "sec" + n + "@it.local")
                .put("phone", String.format("+99477%07d", n)).put("password", "Musteri123");
        ok(post("/api/customers", c, STAFF, adminToken()));
        return customerLogin("sec" + n + "@it.local", "Musteri123");
    }

    @Test
    @DisplayName("Tokensiz: 401 və API-nin adi JSON formatı")
    void unauthenticatedJsonEnvelope() {
        Resp r = get("/api/truck", null, null);
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body().path("success").asBoolean(true)).isFalse();
        assertThat(r.body().path("message").asText()).isEqualTo("Giriş tələb olunur");
    }

    @Test
    @DisplayName("Etibarsız token: 401, mesaj səbəbi deyir")
    void invalidTokenMessage() {
        Resp r = get("/api/staff/me", STAFF, "bu-token-yoxdur");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body().path("success").asBoolean(true)).isFalse();
        assertThat(r.body().path("message").asText()).isNotBlank();
    }

    @Test
    @DisplayName("Rol çatmır: 403 və JSON mesaj")
    void forbiddenJsonEnvelope() {
        String editor = newStaff("EDITOR");
        Resp r = get("/api/truck", STAFF, editor);
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.body().path("message").asText()).isEqualTo("Bu bölməyə icazəniz yoxdur");
    }

    @Test
    @DisplayName("Realmlar ayrıdır: müştəri tokeni dispetçerdə, işçi tokeni müştəri və sürücü portalında keçmir")
    void realmsAreIsolated() {
        String customer = newCustomerToken();
        assertThat(get("/api/customer/me", CUSTOMER, customer).status()).isEqualTo(200);

        // eyni token başqa başlıqda / başqa portalda
        assertThat(get("/api/truck", STAFF, customer).status()).isEqualTo(401);
        assertThat(get("/api/driver/me", DRIVER, customer).status()).isEqualTo(401);
        assertThat(get("/api/customer/me", CUSTOMER, adminToken()).status()).isEqualTo(401);
        // işçi başlığı müştəri portalında heç oxunmur
        assertThat(get("/api/customer/me", STAFF, adminToken()).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("Admin hüquqları iyerarxiyadan: SUPER_ADMIN sayt məzmununu və istifadəçiləri dəyişir, ADMIN də")
    void roleHierarchy() {
        String admin = newStaff("ADMIN");
        assertThat(get("/api/staff/users", STAFF, admin).status()).isEqualTo(200);
        assertThat(get("/api/truck", STAFF, admin).status()).isEqualTo(200);
        ObjectNode site = (ObjectNode) ok(get("/api/site", null, null)).data().deepCopy();
        assertThat(put("/api/site", site, STAFF, admin).status()).isEqualTo(200);
        assertThat(put("/api/site", site, STAFF, adminToken()).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("Açıq ünvanlar köhnə/yanlış tokenlə də işləyir (giriş, sayt məzmunu)")
    void publicEndpointsIgnoreStaleToken() {
        assertThat(get("/api/site", STAFF, "kohne-token").status()).isEqualTo(200);
        Resp login = post("/api/staff/login", obj().put("email", ADMIN_EMAIL).put("password", ADMIN_PASSWORD), STAFF, "kohne-token");
        assertThat(login.status()).isEqualTo(200);
    }

    @Test
    @DisplayName("Logout tokeni dərhal ləğv edir (opaque token, JWT deyil)")
    void logoutRevokesImmediately() {
        String token = newStaff("DISPATCHER");
        assertThat(get("/api/truck", STAFF, token).status()).isEqualTo(200);
        ok(post("/api/staff/logout", null, STAFF, token));
        assertThat(get("/api/truck", STAFF, token).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("Təhlükəsizlik başlıqları API cavablarında var")
    void securityHeaders() {
        Resp r = get("/api/site", null, null);
        var h = r.headers();
        assertThat(h.firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(h.firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(h.firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(h.firstValue("Content-Security-Policy")).hasValueSatisfying(v -> assertThat(v).contains("frame-ancestors 'none'"));
        assertThat(h.firstValue("Strict-Transport-Security")).hasValueSatisfying(v -> assertThat(v).contains("max-age="));
        assertThat(h.firstValue("Permissions-Policy")).isPresent();
        assertThat(h.firstValue("Set-Cookie")).isEmpty();   // STATELESS: sessiya cookie-si yoxdur
    }

    @Test
    @DisplayName("CORS: icazəli origin preflight keçir, yad origin rədd olunur")
    void corsPreflight() throws Exception {
        HttpResponse<String> allowed = raw("OPTIONS", "/api/truck", Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "GET",
                "Access-Control-Request-Headers", "x-staff-token"));
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost:5173");

        HttpResponse<String> foreign = raw("OPTIONS", "/api/truck", Map.of(
                "Origin", "https://evil.example",
                "Access-Control-Request-Method", "GET"));
        assertThat(foreign.statusCode()).isEqualTo(403);
        assertThat(foreign.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    @DisplayName("SSE axını tokensiz: 401, gövdəsiz (EventSource JSON oxumur)")
    void sseWithoutToken() throws Exception {
        HttpResponse<String> r = raw("GET", "/api/staff/notifications/stream", Map.of("Accept", "text/event-stream"));
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.body()).isEmpty();
    }

    @Test
    @DisplayName("Actuator health tokensiz açıqdır (Docker HEALTHCHECK); API-dən kənar naməlum ünvan bağlıdır")
    void actuatorAndDenyByDefault() throws Exception {
        // UP=200 və ya DOWN=503 (məs. testdə SMTP yoxdur) — əsas odur ki, təhlükəsizlik bağlamasın
        assertThat(raw("GET", "/actuator/health", Map.of()).statusCode()).isNotIn(401, 403);
        // API-dən kənar naməlum ünvan: deny by default
        assertThat(raw("GET", "/gizli-yol", Map.of()).statusCode()).isIn(401, 403);
    }
}
