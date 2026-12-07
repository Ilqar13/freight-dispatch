package az.freight.it;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** İşçi girişi və rollar: kim hansı endpoint-ə çata bilər. */
class StaffAuthIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("Tokensiz və yanlış tokenlə qorunan endpoint 401 qaytarır")
    void protectedEndpointsNeedToken() {
        assertThat(get("/api/truck", null, null).status()).isEqualTo(401);
        assertThat(get("/api/truck", STAFF, "yanlis-token").status()).isEqualTo(401);
        assertThat(get("/api/truck", STAFF, adminToken()).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("Yanlış parol 401, tokendə parol yoxdur")
    void wrongPassword() {
        Resp r = post("/api/staff/login", obj().put("email", ADMIN_EMAIL).put("password", "Sehv12345"), null, null);
        assertThat(r.status()).isEqualTo(401);
        Resp me = ok(get("/api/staff/me", STAFF, adminToken()));
        assertThat(me.data().path("role").asText()).isEqualTo("SUPER_ADMIN");
        assertThat(me.data().has("passwordHash")).isFalse();
    }

    @Test
    @DisplayName("Redaktor yalnız saytın məzmununu dəyişir: əməliyyatlar və bildirişlər 403")
    void editorSeesOnlySiteContent() {
        String editor = newStaff("EDITOR");

        assertThat(get("/api/truck", STAFF, editor).status()).isEqualTo(403);
        assertThat(get("/api/order", STAFF, editor).status()).isEqualTo(403);
        assertThat(get("/api/staff/users", STAFF, editor).status()).isEqualTo(403);
        assertThat(get("/api/staff/notifications", STAFF, editor).status()).isEqualTo(403);
        assertThat(get("/api/staff/me", STAFF, editor).status()).isEqualTo(200);

        ObjectNode site = (ObjectNode) ok(get("/api/site", null, null)).data().deepCopy();
        String title = "Test başlığı " + next();
        site.put("heroTitle", title);
        ok(put("/api/site", site, STAFF, editor));

        // Sayt məzmunu açıqdır: tokensiz oxunur və dəyişiklik görünür
        assertThat(ok(get("/api/site", null, null)).data().path("heroTitle").asText()).isEqualTo(title);
    }

    @Test
    @DisplayName("Dispetçer sayt məzmununu və istifadəçiləri dəyişə bilməz")
    void dispatcherCannotEditSiteOrUsers() {
        String dispatcher = newStaff("DISPATCHER");
        assertThat(get("/api/truck", STAFF, dispatcher).status()).isEqualTo(200);

        ObjectNode site = (ObjectNode) ok(get("/api/site", null, null)).data().deepCopy();
        assertThat(put("/api/site", site, STAFF, dispatcher).status()).isEqualTo(403);
        assertThat(post("/api/staff/users", obj().put("fullName", "X").put("email", "x" + next() + "@it.local")
                .put("role", "DISPATCHER").put("password", "Pass12345"), STAFF, dispatcher).status()).isEqualTo(403);
    }

    @Test
    @DisplayName("Admin dispetçer yarada bilər, admin yarada bilməz (bunu yalnız super admin edir)")
    void adminCannotCreateAdmin() {
        String admin = newStaff("ADMIN");
        ObjectNode newAdmin = obj().put("fullName", "Başqa admin").put("email", "adm" + next() + "@it.local")
                .put("role", "ADMIN").put("password", "Admin12345");
        assertThat(post("/api/staff/users", newAdmin, STAFF, admin).status()).isEqualTo(403);

        ObjectNode dispatcher = obj().put("fullName", "Yeni dispetçer").put("email", "dsp" + next() + "@it.local")
                .put("role", "DISPATCHER").put("password", "Disp12345");
        ok(post("/api/staff/users", dispatcher, STAFF, admin));
    }

    @Test
    @DisplayName("Çıxışdan sonra token işləmir")
    void logoutInvalidatesToken() {
        String token = newStaff("DISPATCHER");
        ok(post("/api/staff/logout", null, STAFF, token));
        assertThat(get("/api/staff/me", STAFF, token).status()).isEqualTo(401);
    }
}
