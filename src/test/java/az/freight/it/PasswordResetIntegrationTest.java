package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.util.TokenUtil;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Müştəri parolu bərpası: cavab e-poçtun mövcudluğunu bildirmir; link bir dəfə işləyir, köhnə sessiyalar bağlanır. */
class PasswordResetIntegrationTest extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("Mövcud və olmayan e-poçt üçün eyni cavab")
    void forgotDoesNotRevealAccounts() {
        int n = next();
        ok(post("/api/customers", obj().put("customerType", "INDIVIDUAL").put("name", "Bərpa " + n).put("contactName", "Əlaqə")
                .put("email", "reset" + n + "@it.local").put("phone", String.format("+99477%07d", n)).put("password", "Musteri123"),
                STAFF, adminToken()));
        Resp known = post("/api/customer/password/forgot", obj().put("email", "reset" + n + "@it.local"), null, null);
        Resp unknown = post("/api/customer/password/forgot", obj().put("email", "yoxdur" + n + "@it.local"), null, null);
        assertThat(known.status()).isEqualTo(200);
        assertThat(unknown.status()).isEqualTo(200);
        assertThat(known.body().path("message").asText()).isEqualTo(unknown.body().path("message").asText());
    }

    @Test
    @DisplayName("Link ilə yeni parol: köhnə parol və sessiya işləmir, link ikinci dəfə işləmir")
    void resetWithLink() {
        int n = next();
        long id = ok(post("/api/customers", obj().put("customerType", "INDIVIDUAL").put("name", "Bərpa " + n).put("contactName", "Əlaqə")
                .put("email", "reset" + n + "@it.local").put("phone", String.format("+99477%07d", n)).put("password", "Musteri123"),
                STAFF, adminToken())).id();
        String oldSession = customerLogin("reset" + n + "@it.local", "Musteri123");

        // SMTP testdə yoxdur: tokeni birbaşa bazaya yazırıq (servis də eyni formatda yazır)
        String token = TokenUtil.newToken();
        jdbc.update("INSERT INTO customer_password_reset (token_hash, customer_id, expires_at) VALUES (?, ?, ?)",
                TokenUtil.sha256(token), id, Timestamp.from(Instant.now().plusSeconds(600)));

        assertThat(post("/api/customer/password/reset", obj().put("token", token).put("password", "qisa"), null, null).status())
                .isEqualTo(400);
        ok(post("/api/customer/password/reset", obj().put("token", token).put("password", "YeniParol2026"), null, null));

        assertThat(get("/api/customer/me", CUSTOMER, oldSession).status()).isEqualTo(401);
        assertThat(post("/api/customer/login", obj().put("email", "reset" + n + "@it.local").put("password", "Musteri123"), null, null)
                .status()).isEqualTo(401);
        assertThat(customerLogin("reset" + n + "@it.local", "YeniParol2026")).isNotBlank();
        assertThat(post("/api/customer/password/reset", obj().put("token", token).put("password", "BaskaParol2026"), null, null).status())
                .isEqualTo(400);
    }
}
