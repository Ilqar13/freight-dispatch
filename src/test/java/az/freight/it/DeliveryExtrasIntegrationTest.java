package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Təhvil sübutu (şəkil, imza), müştərinin maşını izləməsi və rəy. */
class DeliveryExtrasIntegrationTest extends IntegrationTestBase {

    private long orderFor(String customer) {
        return ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, customer)).id();
    }

    private Resp photo(long order, String driver, String stage, byte[] bytes) {
        return multipart("/api/driver/orders/" + order + "/proof/photos", DRIVER, driver,
                Part.text("stage", stage), new Part("image", "photo.jpg", "image/jpeg", bytes));
    }

    @Test
    @DisplayName("Sübut, izləmə və rəy: sürücü şəkil+imza əlavə edir, müştəri maşını görür, sonra qiymət verir")
    void proofTrackingAndRating() {
        String customer = activeCustomer();
        String stranger = activeCustomer();
        long truck = newTruck(40.40, 49.85);
        String driver = driverLogin(newDriver(truck), "654321");
        long order = orderFor(customer);

        // Maşın təyin olunmayıb: izləmə gizlidir, rəy vermək olmaz
        assertThat(ok(get("/api/customer/orders/" + order + "/tracking", CUSTOMER, customer)).data().path("visible").asBoolean()).isFalse();
        assertThat(put("/api/customer/orders/" + order + "/rating", obj().put("stars", 5), CUSTOMER, customer).status()).isEqualTo(409);

        ok(post("/api/order/" + order + "/assign", obj().put("truckId", truck), STAFF, adminToken()));
        JsonNode track = ok(get("/api/customer/orders/" + order + "/tracking", CUSTOMER, customer)).data();
        assertThat(track.path("visible").asBoolean()).isTrue();
        assertThat(track.path("target").asText()).isEqualTo("PICKUP");
        assertThat(track.path("lat").asDouble()).isEqualTo(40.40);
        assertThat(track.path("stale").asBoolean()).isFalse();
        assertThat(track.has("plate")).isFalse();   // nömrə, sürücü müştəriyə verilmir
        assertThat(get("/api/customer/orders/" + order + "/tracking", CUSTOMER, stranger).status()).isEqualTo(404);

        // Yükləmə şəkli: GPS yeri ilə; saxta "şəkil" (HTML) və boşaltma mərhələsi hələ qəbul olunmur
        JsonNode proof = ok(photo(order, driver, "LOADING", png())).data();
        assertThat(proof.path("photos").size()).isEqualTo(1);
        assertThat(proof.path("photos").get(0).path("lat").asDouble()).isEqualTo(40.40);
        assertThat(photo(order, driver, "LOADING", "<html><script>x</script>".getBytes(StandardCharsets.UTF_8)).status()).isEqualTo(415);
        assertThat(photo(order, driver, "UNLOADING", png()).status()).isEqualTo(409);
        assertThat(photo(order, driver, "OTHER", png()).status()).isEqualTo(400);

        // Səhv şəkli silmək
        long extra = ok(photo(order, driver, "LOADING", png())).data().path("photos").get(1).path("id").asLong();
        JsonNode afterDelete = ok(call("DELETE", "/api/driver/orders/" + order + "/proof/photos/" + extra, null, DRIVER, driver)).data();
        assertThat(afterDelete.path("photos").size()).isEqualTo(1);

        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driver));
        assertThat(ok(get("/api/customer/orders/" + order + "/tracking", CUSTOMER, customer)).data().path("target").asText()).isEqualTo("DEST");

        ok(photo(order, driver, "UNLOADING", png()));
        String sig = "/api/driver/orders/" + order + "/proof/signature";
        assertThat(multipart(sig, DRIVER, driver, Part.text("receiverName", "Əli Məmmədov")).status()).isEqualTo(400);
        JsonNode signed = ok(multipart(sig, DRIVER, driver, Part.text("receiverName", "Əli Məmmədov"),
                new Part("image", "imza.png", "image/png", png()), Part.text("remark", "Bir qutu əzilib"))).data();
        assertThat(signed.path("signature").path("signed").asBoolean()).isTrue();
        // Yenidən: imzalamadı, səbəb yazıldı (əvvəlkini əvəz edir)
        JsonNode refused = ok(multipart(sig, DRIVER, driver, Part.text("receiverName", "Əli Məmmədov"),
                Part.text("refusalReason", "Tələsirdi"))).data();
        assertThat(refused.path("signature").path("signed").asBoolean()).isFalse();
        ok(multipart(sig, DRIVER, driver, Part.text("receiverName", "Əli Məmmədov"), new Part("image", "imza.png", "image/png", png())));

        ok(post("/api/driver/orders/" + order + "/deliver", null, DRIVER, driver));
        assertThat(ok(get("/api/customer/orders/" + order + "/tracking", CUSTOMER, customer)).data().path("visible").asBoolean()).isFalse();

        // Müştəri və dispetçer sübutu görür, başqa müştəri yox
        JsonNode seen = ok(get("/api/customer/orders/" + order + "/proof", CUSTOMER, customer)).data();
        assertThat(seen.path("photos").size()).isEqualTo(2);
        assertThat(seen.path("signature").path("receiverName").asText()).isEqualTo("Əli Məmmədov");
        long pid = seen.path("photos").get(0).path("id").asLong();
        Bytes img = download("/api/customer/orders/" + order + "/proof/photos/" + pid, CUSTOMER, customer);
        assertThat(img.status()).isEqualTo(200);
        assertThat(img.contentType()).startsWith("image/png");
        assertThat(img.body()).isEqualTo(png());
        assertThat(download("/api/customer/orders/" + order + "/proof/signature", CUSTOMER, customer).status()).isEqualTo(200);
        assertThat(download("/api/order/" + order + "/proof/photos/" + pid, STAFF, adminToken()).status()).isEqualTo(200);
        assertThat(ok(get("/api/order/" + order + "/proof", STAFF, adminToken())).data().path("photos").size()).isEqualTo(2);
        assertThat(get("/api/customer/orders/" + order + "/proof", CUSTOMER, stranger).status()).isEqualTo(404);
        assertThat(download("/api/customer/orders/" + order + "/proof/photos/" + pid, CUSTOMER, stranger).status()).isEqualTo(404);
        assertThat(ok(get("/api/driver/orders/" + order + "/proof", DRIVER, driver)).data().path("photos").size()).isEqualTo(2);
        // Çatdırılıb: şəkil silmək olmaz
        assertThat(call("DELETE", "/api/driver/orders/" + order + "/proof/photos/" + pid, null, DRIVER, driver).status()).isEqualTo(409);

        // Rəy: aşağı qiymət dispetçerə xəbər, bildirişdə görünür, sonra dəyişdirilir
        String rate = "/api/customer/orders/" + order + "/rating";
        assertThat(put(rate, obj().put("stars", 0), CUSTOMER, customer).status()).isEqualTo(400);
        assertThat(put(rate, obj().put("stars", 5), CUSTOMER, stranger).status()).isEqualTo(404);
        JsonNode r = ok(put(rate, obj().put("stars", 2).put("comment", "Gecikdi"), CUSTOMER, customer)).data();
        assertThat(r.path("stars").asInt()).isEqualTo(2);
        assertThat(ok(get("/api/order/" + order + "/rating", STAFF, adminToken())).data().path("comment").asText()).isEqualTo("Gecikdi");
        awaitNotification("staff", STAFF, adminToken(), kindForOrder("RATING", order));
        JsonNode delivered = awaitNotification("customer", CUSTOMER, customer, kindForOrder("DELIVERED", order));
        assertThat(delivered.path("rating").path("stars").asInt()).isEqualTo(2);

        JsonNode low = ok(get("/api/ratings?maxStars=2&size=100", STAFF, adminToken())).body();
        assertThat(low.path("data").toString()).contains("\"orderId\":" + order);
        ok(put(rate, obj().put("stars", 5), CUSTOMER, customer));
        assertThat(ok(get("/api/customer/orders/" + order + "/rating", CUSTOMER, customer)).data().path("comment").isNull()).isTrue();
        assertThat(ok(get("/api/ratings?maxStars=2&size=100", STAFF, adminToken())).data().toString()).doesNotContain("\"orderId\":" + order + ",");

        JsonNode summary = ok(get("/api/ratings/summary", STAFF, adminToken())).data();
        assertThat(summary.path("count").asLong()).isPositive();
        assertThat(summary.path("stars").size()).isEqualTo(5);
        assertThat(summary.path("drivers").toString()).contains("Test Sürücü");
        assertThat(get("/api/ratings", CUSTOMER, customer).status()).isIn(401, 403);
    }
}
