package az.freight.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Yolda nasazlıq: maşın dayanır → ən yaxın boş maşın əvəzedici təyin olunur → yeni sürücü yükü götürüb çatdırır.
 * Bölgə: Lənkəran (başqa testlərin maşınları çox uzaqdadır).
 */
class IncidentFlowIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("Nasazlıqda əvəzedici avtomatik təyin olunur, yük götürülür və çatdırılır")
    void breakdownAndReplacement() {
        long broken = newTruck(38.75, 48.85);
        String driverA = driverLogin(newDriver(broken), "654321");
        long rescue = newTruck(38.80, 48.80);
        String driverB = driverLogin(newDriver(rescue), "654321");

        long order = newOrder(38.76, 48.86, 39.20, 48.50);
        ok(post("/api/order/" + order + "/assign", obj().put("truckId", broken), STAFF, adminToken()));
        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driverA));

        // Başqa sürücü bu reys üçün nasazlıq bildirə bilməz
        assertThat(post("/api/driver/orders/" + order + "/breakdown", obj().put("type", "ENGINE"), DRIVER, driverB).status())
                .isEqualTo(403);

        JsonNode incident = ok(post("/api/driver/orders/" + order + "/breakdown",
                obj().put("type", "ENGINE").put("description", "Mühərrik qızdı").put("lat", 38.90).put("lon", 48.70),
                DRIVER, driverA)).data();
        assertThat(incident.path("status").asText()).isEqualTo("REPLACEMENT_ASSIGNED");
        assertThat(incident.path("replacementTruckId").asLong()).isEqualTo(rescue);

        assertThat(truckStatus(broken)).isEqualTo("MAINTENANCE");
        assertThat(truckStatus(rescue)).isEqualTo("BUSY");
        assertThat(orderStatus(order)).isEqualTo("TRUCK_ASSIGNED");

        // Dispetçerə nasazlıq, əvəzedici sürücüyə yeni reys bildirişi
        awaitNotification("staff", STAFF, adminToken(), kindForOrder("BREAKDOWN", order));
        awaitNotification("driver", DRIVER, driverB, kindForOrder("REPLACEMENT_ASSIGNED", order));

        // Yük götürülməmiş yola çıxmaq olmaz
        assertThat(post("/api/driver/orders/" + order + "/start", null, DRIVER, driverB).status()).isEqualTo(409);

        ok(post("/api/driver/orders/" + order + "/pickup", null, DRIVER, driverB));
        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driverB));
        ok(post("/api/driver/orders/" + order + "/deliver", null, DRIVER, driverB));
        assertThat(orderStatus(order)).isEqualTo("DELIVERED");
        assertThat(truckStatus(rescue)).isEqualTo("FREE");
        assertThat(truckStatus(broken)).isEqualTo("MAINTENANCE");   // təmir təsdiqlənənə qədər

        ok(post("/api/driver/truck/repaired", null, DRIVER, driverA));
        assertThat(truckStatus(broken)).isEqualTo("FREE");
    }
}
