package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.util.Totp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** İşçinin iki mərhələli girişi: quraşdırma → parol + kod; kodsuz 428; admin sıfırlayır. */
class StaffTwoFactorIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("2FA açılandan sonra giriş kod tələb edir, admin sıfırlayanda yenə parol kifayətdir")
    void totpFlow() {
        int n = next();
        String email = "totp" + n + "@it.local";
        ok(post("/api/staff/users", obj().put("fullName", "2FA Test " + n).put("email", email)
                .put("role", "DISPATCHER").put("password", "Dispetcer123"), STAFF, adminToken()));
        String token = staffLogin(email, "Dispetcer123");

        String secret = ok(post("/api/staff/2fa/setup", obj(), STAFF, token)).data().path("secret").asText();
        long now = Totp.step(System.currentTimeMillis() / 1000);
        assertThat(post("/api/staff/2fa/enable", obj().put("code", "000000"), STAFF, token).status()).isEqualTo(400);
        ok(post("/api/staff/2fa/enable", obj().put("code", Totp.code(secret, now)), STAFF, token));
        assertThat(ok(get("/api/staff/me", STAFF, token)).data().path("twoFactorEnabled").asBoolean()).isTrue();

        Resp noCode = post("/api/staff/login", obj().put("email", email).put("password", "Dispetcer123"), null, null);
        assertThat(noCode.status()).isEqualTo(428);
        Resp wrong = post("/api/staff/login", obj().put("email", email).put("password", "Dispetcer123").put("code", "111111"), null, null);
        assertThat(wrong.status()).isEqualTo(401);
        // Növbəti addımın kodu (enable-də işlənən kod təkrar qəbul olunmur)
        Resp good = post("/api/staff/login", obj().put("email", email).put("password", "Dispetcer123")
                .put("code", Totp.code(secret, now + 1)), null, null);
        assertThat(good.status()).isEqualTo(200);

        long id = ok(get("/api/staff/me", STAFF, token)).data().path("id").asLong();
        ok(post("/api/staff/users/" + id + "/2fa/reset", obj(), STAFF, adminToken()));
        assertThat(staffLogin(email, "Dispetcer123")).isNotBlank();
    }
}
