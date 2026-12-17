package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Qiymət avtomatik yazılır, endirim tarixçəyə görədir, ödəniş (sınaq provayderi) bir dəfə qeyd olunur. */
class PaymentIntegrationTest extends IntegrationTestBase {

    /** Yeni aktiv müştəri və onun tokeni. */
    private String newCustomer() {
        int n = next();
        long id = ok(post("/api/customer/register", obj().put("customerType", "INDIVIDUAL").put("name", "Ödəyici " + n)
                .put("contactName", "Əlaqə " + n).put("email", "payer" + n + "@it.local")
                .put("phone", String.format("+99455%07d", n)).put("password", "Odeyici123"), null, null)).id();
        ObjectNode c = (ObjectNode) ok(get("/api/customers/" + id, STAFF, adminToken())).data().deepCopy();
        c.put("status", "ACTIVE");
        ok(put("/api/customers/" + id, c, STAFF, adminToken()));
        return customerLogin("payer" + n + "@it.local", "Odeyici123");
    }

    /** Brauzer kimi (HTML səhifə). */
    private HttpResponse<String> browser(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "text/html,*/*").GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private String html(String path) throws Exception {
        HttpResponse<String> r = browser(path);
        assertThat(r.statusCode()).isEqualTo(200);
        return r.body();
    }

    @Test
    @DisplayName("Müştəri sifarişi: qiymət serverdə hesablanır, ilk sifarişə endirim, müştəri qiymət yaza bilmir")
    void customerOrderIsPricedByServer() {
        String token = newCustomer();
        ObjectNode body = orderBody(40.40, 49.85, 40.68, 46.36).put("price", 1);   // müştəri 1 AZN yazmağa çalışır
        JsonNode o = ok(post("/api/customer/orders", body, CUSTOMER, token)).data();
        assertThat(o.path("estimatedPrice").asDouble()).isGreaterThan(100);
        assertThat(o.path("discountPercent").asDouble()).isEqualTo(5);
        assertThat(o.path("discountReason").asText()).contains("İlk sifariş");
        assertThat(o.path("price").asDouble()).isEqualTo(Math.round(o.path("estimatedPrice").asDouble() * 0.95));
        assertThat(o.path("paymentStatus").asText()).isEqualTo("UNPAID");

        // İkinci sifariş artıq "ilk" deyil
        JsonNode second = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.68, 46.36), CUSTOMER, token)).data();
        assertThat(second.path("discountPercent").asDouble()).isZero();

        JsonNode summary = ok(get("/api/customer/payments/summary", CUSTOMER, token)).data();
        assertThat(summary.path("orders").size()).isEqualTo(2);
        assertThat(summary.path("total").asDouble()).isGreaterThan(0);
        assertThat(summary.path("overdue").asDouble()).isZero();
        assertThat(summary.path("cardEnabled").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("Kartla ödəniş: link → sınaq səhifəsi → ödənildi; təkrar bildiriş və təkrar ödəniş yoxdur")
    void cardPaymentMarksOrderPaidOnce() throws Exception {
        String token = newCustomer();
        long orderId = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.68, 46.36), CUSTOMER, token)).id();

        JsonNode link = ok(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token)).data();
        String url = link.path("url").asText();
        assertThat(url).startsWith("/api/payments/dev/FD" + orderId + "-");
        // Eyni linki yenidən istəyəndə yeni ödəniş yaranmır
        assertThat(ok(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token)).data().path("url").asText()).isEqualTo(url);

        assertThat(html(url)).contains("Sınaq ödənişi", "Ödə");
        Resp done = post(url + "/complete?ok=true", null, null, null);
        assertThat(done.status()).isEqualTo(303);
        assertThat(done.headers().firstValue("Location")).hasValue("/?payment=success");

        JsonNode paid = ok(get("/api/customer/orders/" + orderId, CUSTOMER, token)).data();
        assertThat(paid.path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(paid.path("paidAmount").asDouble()).isEqualTo(paid.path("price").asDouble());

        // Təkrar bildiriş: heç nə dəyişmir; ödənmiş sifarişə link və qiymət dəyişikliyi yoxdur
        assertThat(post(url + "/complete?ok=true", null, null, null).status()).isEqualTo(303);
        assertThat(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token).status()).isEqualTo(409);
        assertThat(put("/api/order/" + orderId + "/price", obj().put("price", 10), STAFF, adminToken()).status()).isEqualTo(409);

        JsonNode history = ok(get("/api/order/" + orderId + "/payments", STAFF, adminToken())).data();
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0).path("status").asText()).isEqualTo("SUCCESS");
        assertThat(ok(get("/api/order/" + orderId + "/events", STAFF, adminToken())).data().toString()).contains("Ödəniş alındı");

        // Başqa müştəri bu sifarişi ödəyə bilməz; provayder bildirişi sınaq rejimində yoxdur
        assertThat(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, newCustomer()).status()).isEqualTo(404);
        assertThat(call("POST", "/api/payments/epoint/result", null, null, null).status()).isIn(400, 404, 415);
    }

    @Test
    @DisplayName("İmtina: sifariş ödənilməmiş qalır, yenidən cəhd etmək olur")
    void declinedCardPaymentKeepsOrderUnpaid() throws Exception {
        String token = newCustomer();
        long orderId = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, token)).id();
        String url = ok(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token)).data().path("url").asText();
        Resp declined = post(url + "/complete?ok=false", null, null, null);
        assertThat(declined.headers().firstValue("Location")).hasValue("/?payment=failed");
        assertThat(ok(get("/api/customer/orders/" + orderId, CUSTOMER, token)).data().path("paymentStatus").asText()).isEqualTo("UNPAID");

        String again = ok(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token)).data().path("url").asText();
        assertThat(again).isNotEqualTo(url);
        assertThat(browser("/api/payments/dev/UNKNOWN").statusCode()).isEqualTo(404);
    }

    @Test
    @DisplayName("Dispetçer: qiyməti dəyişir, nağd ödənişi qeyd edir; az məbləğ və kart qəbul olunmur")
    void dispatcherSetsPriceAndRecordsCash() {
        String token = newCustomer();
        long orderId = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.68, 46.36), CUSTOMER, token)).id();
        String oldLink = ok(post("/api/customer/orders/" + orderId + "/pay", null, CUSTOMER, token)).data().path("url").asText();

        JsonNode priced = ok(put("/api/order/" + orderId + "/price", obj().put("price", 450).put("reason", "Razılaşma"),
                STAFF, adminToken())).data();
        assertThat(priced.path("price").asDouble()).isEqualTo(450);
        assertThat(put("/api/order/" + orderId + "/price", obj().put("price", -5), STAFF, adminToken()).status()).isEqualTo(400);
        // Köhnə link (köhnə məbləğ) artıq işləmir
        post(oldLink + "/complete?ok=true", null, null, null);
        assertThat(ok(get("/api/customer/orders/" + orderId, CUSTOMER, token)).data().path("paymentStatus").asText()).isEqualTo("UNPAID");

        String path = "/api/order/" + orderId + "/payments";
        assertThat(post(path, obj().put("amount", 10), STAFF, adminToken()).status()).isEqualTo(400);   // üsul yoxdur
        assertThat(post(path, obj().put("method", "CASH").put("amount", 500), STAFF, adminToken()).status()).isEqualTo(400);   // qalıqdan çox
        // Qismən ödəniş (avans), sonra qalığın hamısı
        ok(post(path, obj().put("method", "CASH").put("amount", 100), STAFF, adminToken()));
        JsonNode partial = ok(get("/api/customer/orders/" + orderId, CUSTOMER, token)).data();
        assertThat(partial.path("paymentStatus").asText()).isEqualTo("PARTIAL");
        assertThat(partial.path("paidAmount").asDouble()).isEqualTo(100);
        JsonNode cash = ok(post(path, obj().put("method", "CASH").put("note", "Sürücü aldı"), STAFF, adminToken())).data();
        assertThat(cash.path("amount").asDouble()).isEqualTo(350);
        assertThat(cash.path("provider").asText()).isEqualTo("MANUAL");
        assertThat(post(path, obj().put("method", "BANK_TRANSFER"), STAFF, adminToken()).status()).isEqualTo(409);

        JsonNode summary = ok(get("/api/customer/payments/summary", CUSTOMER, token)).data();
        assertThat(summary.path("orders").size()).isZero();

        // Ləğv olunmuş sifarişə ödəniş olmaz
        long cancelled = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, token)).id();
        ok(put("/api/order/" + cancelled + "/status", obj().put("status", "CANCELLED").put("reason", "test"), STAFF, adminToken()));
        assertThat(post("/api/customer/orders/" + cancelled + "/pay", null, CUSTOMER, token).status()).isEqualTo(409);
    }

    @Test
    @DisplayName("Dispetçerin sifarişində təxmin yazılır, qiyməti dispetçer özü qoyur")
    void staffOrderKeepsDispatcherPrice() {
        JsonNode o = ok(post("/api/order", orderBody(40.40, 49.85, 40.68, 46.36).put("price", 777), STAFF, adminToken())).data();
        assertThat(o.path("price").asDouble()).isEqualTo(777);
        assertThat(o.path("estimatedPrice").asDouble()).isGreaterThan(100);
    }
}
