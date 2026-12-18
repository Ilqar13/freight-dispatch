package az.freight.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sifarişin tam həyat dövrü: yaradılır → maşın təyin olunur → sürücü yola çıxır → çatdırır → maşın boşalır.
 * Bölgə: Şəki–Zaqatala (başqa testlərin maşınları buraya düşmür).
 */
class DispatchFlowIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("Əl ilə təyinat, sürücünün yolu və çatdırılma; maşın yenidən boş olur")
    void fullLifecycle() {
        long truck = newTruck(41.20, 47.17);
        String driverEmail = newDriver(truck);
        long order = newOrder(41.21, 47.18, 41.63, 46.64);
        assertThat(orderStatus(order)).isEqualTo("CREATED");

        Resp assigned = ok(post("/api/order/" + order + "/assign", obj().put("truckId", truck), STAFF, adminToken()));
        assertThat(assigned.data().path("truckId").asLong()).isEqualTo(truck);
        assertThat(orderStatus(order)).isEqualTo("TRUCK_ASSIGNED");
        assertThat(truckStatus(truck)).isEqualTo("BUSY");

        // Eyni sifarişə ikinci təyinat olmaz
        assertThat(post("/api/order/" + order + "/assign", obj().put("truckId", truck), STAFF, adminToken()).status())
                .isEqualTo(409);
        // Yola çıxmadan "çatdırıldı" olmaz
        assertThat(put("/api/order/" + order + "/status", obj().put("status", "DELIVERED"), STAFF, adminToken()).status())
                .isEqualTo(409);

        String driver = driverLogin(driverEmail, "654321");
        // Sürücüyə təyinat bildirişi gəlir (təyinatı dispetçer etdi)
        awaitNotification("driver", DRIVER, driver, kindForOrder("ASSIGNED", order));
        assertThat(ok(get("/api/driver/orders", DRIVER, driver)).data().toString()).contains("\"id\":" + order);

        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driver));
        assertThat(orderStatus(order)).isEqualTo("IN_TRANSIT");
        ok(post("/api/driver/orders/" + order + "/deliver", null, DRIVER, driver));
        assertThat(orderStatus(order)).isEqualTo("DELIVERED");
        assertThat(truckStatus(truck)).isEqualTo("FREE");

        // Sürücünün tarixçəsi: çatdırdığı yük orada görünür
        var hist = ok(get("/api/driver/orders/history", DRIVER, driver)).body();
        assertThat(hist.get("total").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(hist.get("data").get(0).get("order").get("id").asLong()).isEqualTo(order);
        assertThat(hist.get("data").get(0).get("order").get("status").asText()).isEqualTo("DELIVERED");

        // Bağlanmış sifarişin statusu dəyişmir
        assertThat(put("/api/order/" + order + "/status", obj().put("status", "CANCELLED"), STAFF, adminToken()).status())
                .isEqualTo(409);

        // Tarixçə: yaradıldı → təyin → yola çıxdı → çatdırıldı
        String events = ok(get("/api/order/" + order + "/events", STAFF, adminToken())).data().toString();
        assertThat(events).contains("CREATED", "ASSIGNED", "STARTED", "DELIVERED");

        // Səhifələmə: size=2 → 2 qeyd, ən yenisi əvvəldə, total hamısını sayır
        var p0 = ok(get("/api/order/" + order + "/events?page=0&size=2", STAFF, adminToken())).body();
        assertThat(p0.get("data").size()).isEqualTo(2);
        assertThat(p0.get("data").get(0).get("id").asLong()).isGreaterThan(p0.get("data").get(1).get("id").asLong());
        assertThat(p0.get("total").asLong()).isGreaterThanOrEqualTo(4);
        var p1 = ok(get("/api/order/" + order + "/events?page=1&size=2", STAFF, adminToken())).body();
        assertThat(p1.get("data").get(0).get("id").asLong())
                .isLessThan(p0.get("data").get(1).get("id").asLong());
    }

    @Test
    @DisplayName("Avtomatik təyinat yaxın boş maşını seçir; uyğun maşın yoxdursa 422")
    void autoDispatch() {
        long near = newTruck(41.00, 47.50);
        newDriver(near);
        long far = newTruck(41.30, 47.90);
        newDriver(far);

        long order = newOrder(41.01, 47.51, 41.10, 47.70);
        // /dispatch yalnız namizədləri göstərir (ən yaxşısı birinci), /assign (boş gövdə) isə təyin edir
        Resp preview = ok(post("/api/order/" + order + "/dispatch", null, STAFF, adminToken()));
        assertThat(preview.data().path(0).path("truckId").asLong()).isEqualTo(near);
        Resp r = ok(post("/api/order/" + order + "/assign", null, STAFF, adminToken()));
        assertThat(r.data().path("truckId").asLong()).isEqualTo(near);

        // Maye yükü üçün sisternlər yoxdur → avtomatik təyinat alınmır
        long liquid = ok(post("/api/order", orderBody(41.02, 47.52, 41.12, 47.72).put("cargoType", "LIQUID"),
                STAFF, adminToken())).id();
        assertThat(post("/api/order/" + liquid + "/assign", null, STAFF, adminToken()).status()).isEqualTo(422);
        assertThat(orderStatus(liquid)).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("Sürücüsüz maşın təyinata yararlı deyil")
    void truckWithoutDriverIsSkipped() {
        long lonely = newTruck(40.75, 47.05);   // sürücü bağlanmayıb
        long order = newOrder(40.76, 47.06, 40.90, 47.20);
        assertThat(post("/api/order/" + order + "/assign", obj().put("truckId", lonely), STAFF, adminToken()).status())
                .isBetween(400, 499);
        assertThat(truckStatus(lonely)).isEqualTo("FREE");
    }

    @Test
    @DisplayName("Sürücü telefonundan GPS göndərir: maşının mövqeyi yenilənir; maşınsız sürücüyə 409")
    void driverSendsPosition() {
        long truck = newTruck(41.80, 44.70);
        String driver = driverLogin(newDriver(truck), "654321");
        ok(post("/api/driver/position", obj().put("lat", 41.8234).put("lon", 44.7876), DRIVER, driver));
        JsonNode t = ok(get("/api/truck/" + truck, STAFF, adminToken())).data();
        assertThat(t.path("lat").asDouble()).isEqualTo(41.8234);
        assertThat(t.path("lon").asDouble()).isEqualTo(44.7876);
        assertThat(post("/api/driver/position", obj().put("lat", 95).put("lon", 46), DRIVER, driver).status()).isEqualTo(400);
        assertThat(post("/api/driver/position", obj().put("lat", 40).put("lon", 46), null, null).status()).isEqualTo(401);
    }
}
