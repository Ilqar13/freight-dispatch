package az.freight.it;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Müştəri: qeydiyyat → təsdiq → sifariş; müştərilər bir-birinin sifarişini görmür. */
class CustomerFlowIntegrationTest extends IntegrationTestBase {

    private ObjectNode registration(int n, String password) {
        return obj().put("customerType", "INDIVIDUAL").put("name", "Test Müştəri " + n)
                .put("contactName", "Əlaqə " + n).put("email", "Customer" + n + "@IT.local")
                .put("phone", String.format("+99470%07d", n)).put("password", password);
    }

    @Test
    @DisplayName("Qeydiyyatdan keçən müştəri təsdiqə qədər sifariş verə bilmir, təsdiqdən sonra verir")
    void registerApproveOrder() {
        int n = next();
        long customerId = ok(post("/api/customer/register", registration(n, "Musteri123"), null, null)).id();
        assertThat(ok(get("/api/customers/" + customerId, STAFF, adminToken())).data().path("status").asText())
                .isEqualTo("PENDING");

        // E-poçt kiçik hərflə saxlanır: girişdə böyük/kiçik hərf fərq etmir
        String token = customerLogin("customer" + n + "@it.local", "Musteri123");
        ObjectNode order = orderBody(40.40, 49.85, 40.60, 49.95);
        assertThat(post("/api/customer/orders", order, CUSTOMER, token).status()).isEqualTo(403);

        // Dispetçer təsdiqləyir
        ObjectNode c = (ObjectNode) ok(get("/api/customers/" + customerId, STAFF, adminToken())).data().deepCopy();
        c.put("status", "ACTIVE");
        ok(put("/api/customers/" + customerId, c, STAFF, adminToken()));

        Resp created = ok(post("/api/customer/orders", order, CUSTOMER, token));
        long orderId = created.id();
        assertThat(created.data().path("customerId").asLong()).isEqualTo(customerId);
        assertThat(created.data().path("status").asText()).isEqualTo("CREATED");
        assertThat(ok(get("/api/customer/orders", CUSTOMER, token)).body().toString()).contains(String.valueOf(orderId));

        // Dispetçerə "yeni sifariş" bildirişi gəlir
        awaitNotification("staff", STAFF, adminToken(), kindForOrder("CREATED", orderId));
    }

    @Test
    @DisplayName("Müştəri başqasının sifarişini görə və ləğv edə bilmir")
    void customersAreIsolated() {
        int a = next();
        int b = next();
        ok(post("/api/customers", registration(a, "Musteri123"), STAFF, adminToken()));   // dispetçer yaradır: dərhal aktiv
        ok(post("/api/customers", registration(b, "Musteri456"), STAFF, adminToken()));
        String tokenA = customerLogin("customer" + a + "@it.local", "Musteri123");
        String tokenB = customerLogin("customer" + b + "@it.local", "Musteri456");

        long orderA = ok(post("/api/customer/orders", orderBody(40.41, 49.86, 40.61, 49.96), CUSTOMER, tokenA)).id();

        assertThat(get("/api/customer/orders/" + orderA, CUSTOMER, tokenB).status()).isIn(403, 404);
        assertThat(get("/api/customer/orders/" + orderA + "/events", CUSTOMER, tokenB).status()).isIn(403, 404);
        assertThat(post("/api/customer/orders/" + orderA + "/cancel", obj(), CUSTOMER, tokenB).status()).isIn(403, 404);
        assertThat(ok(get("/api/customer/orders", CUSTOMER, tokenB)).data().toString()).doesNotContain("\"id\":" + orderA + ",");

        // Sahibi ləğv edə bilər (maşın hələ təyin olunmayıb)
        ok(post("/api/customer/orders/" + orderA + "/cancel", obj().put("reason", "test"), CUSTOMER, tokenA));
        assertThat(orderStatus(orderA)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Müştəri tokeni dispetçer API-sinə keçmir")
    void customerTokenIsNotStaffToken() {
        int n = next();
        ok(post("/api/customers", registration(n, "Musteri123"), STAFF, adminToken()));
        String token = customerLogin("customer" + n + "@it.local", "Musteri123");
        assertThat(get("/api/truck", STAFF, token).status()).isEqualTo(401);
        assertThat(get("/api/customer/me", CUSTOMER, "yanlis").status()).isEqualTo(401);
    }
}
