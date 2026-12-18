package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Hesablar: çatdırılmış sifariş hesab olur, qismən ödəniş, ləğv (storno), borclular, müştərinin hesabları, rekvizitlər. */
class FinanceIntegrationTest extends IntegrationTestBase {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Baku"));

    /** Müştərinin çatdırılmış sifarişi. */
    private long deliveredOrder(String customer) {
        long truck = newTruck(40.40, 49.85);
        String driver = driverLogin(newDriver(truck), "654321");
        long order = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, customer)).id();
        ok(post("/api/order/" + order + "/assign", obj().put("truckId", truck), STAFF, adminToken()));
        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driver));
        ok(post("/api/driver/orders/" + order + "/deliver", null, DRIVER, driver));
        return order;
    }

    private JsonNode invoice(long order) {
        return ok(get("/api/finance/invoices/" + order, STAFF, adminToken())).data();
    }

    @Test
    @DisplayName("Qismən ödəniş → ləğv → yeni qiymət → tam ödəniş; siyahılar, borc və borclular uyğun dəyişir")
    void partialPaymentVoidAndSettle() {
        String customer = activeCustomer();
        String stranger = activeCustomer();
        long customerId = ok(get("/api/customer/me", CUSTOMER, customer)).id();

        // Çatdırılmamış sifarişin hesabı yoxdur
        long notYet = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, customer)).id();
        assertThat(get("/api/finance/invoices/" + notYet, STAFF, adminToken()).status()).isEqualTo(404);

        long order = deliveredOrder(customer);
        JsonNode d = invoice(order);
        JsonNode inv = d.path("invoice");
        double price = inv.path("amount").asDouble();
        assertThat(price).isPositive();
        assertThat(inv.path("status").asText()).isEqualTo("UNPAID");
        assertThat(inv.path("invoiceNo").asText()).startsWith("HF-");
        assertThat(inv.path("issuedOn").asText()).isEqualTo(TODAY.toString());
        assertThat(inv.path("remaining").asDouble()).isEqualTo(price);
        assertThat(d.path("buyer").path("name").asText()).startsWith("Müştəri");
        assertThat(d.path("service").path("cargoType").asText()).isEqualTo("DRY_GOODS");

        // Qismən ödəniş: qiymətin yarısı (qısa reysdə qiymət 100 AZN-dən az ola bilər)
        double half = Math.floor(price / 2);
        double rest = Math.round((price - half) * 100) / 100.0;
        String pay = "/api/finance/invoices/" + order + "/payments";
        d = ok(post(pay, obj().put("amount", half).put("method", "CASH").put("paidOn", TODAY.toString()).put("note", "Avans"),
                STAFF, adminToken())).data();
        assertThat(d.path("invoice").path("status").asText()).isEqualTo("PARTIAL");
        assertThat(d.path("invoice").path("paid").asDouble()).isEqualTo(half);
        assertThat(d.path("invoice").path("remaining").asDouble()).isEqualTo(rest);
        assertThat(d.path("payments").get(0).path("paidOn").asText()).isEqualTo(TODAY.toString());
        assertThat(ok(get("/api/order/" + order, STAFF, adminToken())).data().path("paymentStatus").asText()).isEqualTo("PARTIAL");

        // Qalıqdan çox, gələcək tarix, mənfi məbləğ qəbul olunmur
        assertThat(post(pay, obj().put("amount", price).put("method", "CASH"), STAFF, adminToken()).status()).isEqualTo(400);
        assertThat(post(pay, obj().put("amount", 1).put("method", "CASH").put("paidOn", TODAY.plusDays(2).toString()),
                STAFF, adminToken()).status()).isEqualTo(400);
        assertThat(post(pay, obj().put("amount", -1).put("method", "CASH"), STAFF, adminToken()).status()).isEqualTo(400);

        // Müştəri öz hesabını və borcunu görür, başqası yox
        JsonNode mine = ok(get("/api/customer/invoices", CUSTOMER, customer)).data();
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.get(0).path("status").asText()).isEqualTo("PARTIAL");
        JsonNode debts = ok(get("/api/customer/invoices/summary", CUSTOMER, customer)).data().path("debts");
        assertThat(debts.get(0).path("debt").asDouble()).isEqualTo(rest);
        assertThat(ok(get("/api/customer/invoices/" + order, CUSTOMER, customer)).data().path("payments").size()).isEqualTo(1);
        assertThat(get("/api/customer/invoices/" + order, CUSTOMER, stranger).status()).isEqualTo(404);
        assertThat(ok(get("/api/customer/invoices/summary", CUSTOMER, stranger)).data().path("debts").size()).isZero();

        // Dispetçerin siyahıları
        assertThat(ok(get("/api/finance/invoices?filter=OPEN&size=100&customerId=" + customerId, STAFF, adminToken())).data().size()).isEqualTo(1);
        assertThat(ok(get("/api/finance/invoices?filter=PAID&customerId=" + customerId, STAFF, adminToken())).data().size()).isZero();
        String no = inv.path("orderNo").asText();
        assertThat(ok(get("/api/finance/invoices?filter=ALL&q=" + no, STAFF, adminToken())).data().get(0).path("orderId").asLong()).isEqualTo(order);
        assertThat(get("/api/finance/invoices?filter=WHAT", STAFF, adminToken()).status()).isEqualTo(400);
        assertThat(ok(get("/api/finance/debtors", STAFF, adminToken())).data().toString()).contains("\"customerId\":" + customerId);
        assertThat(ok(get("/api/finance/summary", STAFF, adminToken())).data().path("debts").size()).isPositive();

        // Səhv ödənişin ləğvi: səbəbsiz olmaz, iki dəfə olmaz
        long paymentId = d.path("payments").get(0).path("id").asLong();
        String voidPath = "/api/finance/invoices/" + order + "/payments/" + paymentId + "/void";
        assertThat(post(voidPath, obj().put("reason", " "), STAFF, adminToken()).status()).isEqualTo(400);
        d = ok(post(voidPath, obj().put("reason", "Səhv sifarişə yazılıb"), STAFF, adminToken())).data();
        assertThat(d.path("invoice").path("status").asText()).isEqualTo("UNPAID");
        assertThat(d.path("payments").get(0).path("voidedAt").isNull()).isFalse();
        assertThat(post(voidPath, obj().put("reason", "yenə"), STAFF, adminToken()).status()).isEqualTo(409);

        // Qiymət dəyişir, sonra kartla (terminal) tam ödənir
        d = ok(put("/api/finance/invoices/" + order + "/price", obj().put("price", 500), STAFF, adminToken())).data();
        assertThat(d.path("invoice").path("amount").asDouble()).isEqualTo(500);
        d = ok(post(pay, obj().put("amount", 500).put("method", "CARD"), STAFF, adminToken())).data();
        assertThat(d.path("invoice").path("status").asText()).isEqualTo("PAID");
        assertThat(d.path("invoice").path("remaining").asDouble()).isZero();
        assertThat(put("/api/finance/invoices/" + order + "/price", obj().put("price", 400), STAFF, adminToken()).status()).isEqualTo(409);
        assertThat(ok(get("/api/finance/invoices?filter=PAID&customerId=" + customerId, STAFF, adminToken())).data().size()).isEqualTo(1);
        assertThat(ok(get("/api/finance/debtors", STAFF, adminToken())).data().toString()).doesNotContain("\"customerId\":" + customerId + ",");
        assertThat(ok(get("/api/customer/invoices/summary", CUSTOMER, customer)).data().path("debts").size()).isZero();

        // Ödənmiş sifarişə kart linki yoxdur
        assertThat(post("/api/customer/orders/" + order + "/pay", null, CUSTOMER, customer).status()).isEqualTo(409);
    }

    @Test
    @DisplayName("Rekvizitləri yalnız admin dəyişir; VÖEN və ƏDV yoxlanılır; hesabda satıcı kimi görünür")
    void sellerSettings() {
        String dispatcher = newStaff("DISPATCHER");
        assertThat(ok(get("/api/finance/settings", STAFF, dispatcher)).status()).isEqualTo(200);
        assertThat(put("/api/finance/settings", obj().put("sellerName", "X"), STAFF, dispatcher).status()).isEqualTo(403);
        assertThat(put("/api/finance/settings", obj().put("sellerName", "X").put("taxId", "12"), STAFF, adminToken()).status()).isEqualTo(400);
        assertThat(put("/api/finance/settings", obj().put("sellerName", "X").put("vatPercent", 90), STAFF, adminToken()).status()).isEqualTo(400);

        JsonNode s = ok(put("/api/finance/settings", obj().put("sellerName", "Freight Test MMC").put("taxId", "1234567890")
                .put("bankAccount", "AZ00TEST0000000000000000").put("vatPercent", 18), STAFF, adminToken())).data();
        assertThat(s.path("sellerName").asText()).isEqualTo("Freight Test MMC");
        assertThat(s.path("startOn").isNull()).isTrue();

        String customer = activeCustomer();
        long order = deliveredOrder(customer);
        JsonNode seller = invoice(order).path("seller");
        assertThat(seller.path("sellerName").asText()).isEqualTo("Freight Test MMC");
        assertThat(seller.path("vatPercent").asDouble()).isEqualTo(18);
        assertThat(get("/api/finance/invoices", CUSTOMER, customer).status()).isIn(401, 403);
    }
}
