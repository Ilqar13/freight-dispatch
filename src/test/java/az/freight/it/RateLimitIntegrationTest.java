package az.freight.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Qeydiyyat bir IP-dən saatda 5 dəfə (test profilində). Limit dolanda 429 + Retry-After. */
class RateLimitIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("6-cı qeydiyyat cəhdi 429 alır")
    void registerIsLimited() {
        for (int i = 0; i < 5; i++) {
            // Boş forma: doğrulama 400 qaytarır, amma cəhd yenə sayılır
            assertThat(post("/api/customer/register", obj(), null, null).status()).isEqualTo(400);
        }
        Resp limited = post("/api/customer/register", obj(), null, null);
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(limited.body().path("success").asBoolean(true)).isFalse();

        // Limit yalnız POST-a aiddir: açıq səhifələr işləyir
        assertThat(get("/api/site", null, null).status()).isEqualTo(200);
    }
}
