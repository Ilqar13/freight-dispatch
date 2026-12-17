package az.freight.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Push tokenlərinin qeydiyyatı. Firebase testdə söndürülüb: göndərmə yoxdur, yalnız endpoint-lər və baza. */
class PushTokenIntegrationTest extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;

    private String owner(String token) {
        return jdbc.queryForObject("SELECT recipient_type || ':' || recipient_id FROM push_token WHERE token = ?",
                String.class, token);
    }

    private int count(String token) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM push_token WHERE token = ?", Integer.class, token);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("Firebase söndürülübsə config enabled=false qaytarır")
    void configDisabled() {
        Resp r = ok(get("/api/staff/push/config", STAFF, adminToken()));
        assertThat(r.data().path("enabled").asBoolean(true)).isFalse();
        assertThat(r.data().path("apiKey").isNull() || r.data().path("apiKey").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("Token qeyd olunur, başqa hesabla girişdə yeni sahibə keçir, yalnız sahibi silə bilər")
    void registerMoveUnregister() {
        long truckA = newTruck(37.50, 45.00);
        String driverA = driverLogin(newDriver(truckA), "654321");
        long truckB = newTruck(37.60, 45.10);
        String driverB = driverLogin(newDriver(truckB), "654321");
        String token = "test-fcm-token-" + next();

        ok(post("/api/driver/push/token", obj().put("token", token), DRIVER, driverA));
        ok(post("/api/driver/push/token", obj().put("token", token), DRIVER, driverA));   // təkrar: dublikat yoxdur
        assertThat(count(token)).isEqualTo(1);
        String ownerA = owner(token);
        assertThat(ownerA).startsWith("DRIVER:");

        // Eyni telefonda başqa sürücü girdi: token ona keçir
        ok(post("/api/driver/push/token", obj().put("token", token), DRIVER, driverB));
        assertThat(owner(token)).startsWith("DRIVER:").isNotEqualTo(ownerA);

        // Köhnə sahibi artıq onu silə bilməz (səssizcə heç nə olmur)
        ok(post("/api/driver/push/unregister", obj().put("token", token), DRIVER, driverA));
        assertThat(count(token)).isEqualTo(1);

        ok(post("/api/driver/push/unregister", obj().put("token", token), DRIVER, driverB));
        assertThat(count(token)).isZero();
    }

    @Test
    @DisplayName("Boş token 400, tokensiz 401, redaktor 403")
    void validation() {
        assertThat(post("/api/staff/push/token", obj().put("token", ""), STAFF, adminToken()).status()).isEqualTo(400);
        assertThat(post("/api/customer/push/token", obj().put("token", "x"), null, null).status()).isEqualTo(401);
        String editor = newStaff("EDITOR");
        assertThat(post("/api/staff/push/token", obj().put("token", "x"), STAFF, editor).status()).isEqualTo(403);
    }

    private String platform(String token) {
        return jdbc.queryForObject("SELECT platform FROM push_token WHERE token = ?", String.class, token);
    }

    @Test
    @DisplayName("Mobil: platforma saxlanır, eyni cihazın yeni tokeni köhnəsini əvəz edir, DELETE ilə silinir")
    void mobileDevice() {
        long truck = newTruck(37.70, 45.20);
        String driver = driverLogin(newDriver(truck), "654321");
        String oldToken = "android-old-" + next();
        String newToken = "android-new-" + next();
        String device = "pixel-" + next();

        ok(post("/api/driver/push/token", obj().put("token", oldToken).put("platform", "android").put("deviceId", device), DRIVER, driver));
        assertThat(platform(oldToken)).isEqualTo("ANDROID");

        // Firebase tokeni yenilədi (onTokenRefresh): eyni cihaz — köhnə token silinir
        ok(post("/api/driver/push/token", obj().put("token", newToken).put("platform", "ANDROID").put("deviceId", device), DRIVER, driver));
        assertThat(count(oldToken)).isZero();
        assertThat(count(newToken)).isEqualTo(1);

        // Platformasız (köhnə veb klient) = WEB; səhv platforma 400
        String web = "web-" + next();
        ok(post("/api/driver/push/token", obj().put("token", web), DRIVER, driver));
        assertThat(platform(web)).isEqualTo("WEB");
        assertThat(post("/api/driver/push/token", obj().put("token", "x" + next()).put("platform", "windows"), DRIVER, driver).status())
                .isEqualTo(400);

        // Çıxış: DELETE
        ok(call("DELETE", "/api/driver/push/token", obj().put("token", newToken), DRIVER, driver));
        assertThat(count(newToken)).isZero();

        // Oxunmamış say
        assertThat(ok(get("/api/driver/notifications/unread-count", DRIVER, driver)).data().has("unread")).isTrue();
    }
}
