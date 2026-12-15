package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Xəritə API-si (testdə OSM söndürülüb — yalnız məhəllə siyahısı). */
class GeoIntegrationTest extends IntegrationTestBase {

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @Test
    void dispatcherSearchesAreasAndReverse() {
        JsonNode areas = ok(get("/api/geo/areas?city=" + enc("Bakı"), STAFF, adminToken())).data();
        assertThat(areas.size()).isGreaterThan(30);

        JsonNode found = ok(get("/api/geo/search?q=" + enc("Əhməd") + "&city=" + enc("Bakı"), STAFF, adminToken())).data();
        assertThat(found.get(0).path("label").asText()).isEqualTo("Əhmədli");
        assertThat(found.get(0).path("precision").asText()).isEqualTo("AREA");

        JsonNode rev = ok(get("/api/geo/reverse?lat=40.3860&lon=49.9540", STAFF, adminToken())).data();
        assertThat(rev.path("area").asText()).isEqualTo("Əhmədli");
    }

    @Test
    void editorCannotUseGeoAndCustomerHasOwnEndpoint() {
        assertThat(get("/api/geo/search?q=abc", STAFF, newStaff("EDITOR")).status()).isEqualTo(403);
        assertThat(get("/api/customer/geo/search?q=abc", null, null).status()).isEqualTo(401);
    }
}
