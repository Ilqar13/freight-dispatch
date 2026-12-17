package az.freight.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Təyinatın kənar yolları: uyğunluq diaqnozu, sürücünün hovuzdan özü götürməsi, reysin başqa maşına ötürülməsi,
 * boş maşın olmayanda nasazlıq və dispetçerin əvəzedicini əllə seçməsi.
 * Bölgə: Quba–Qusar. Nasazlıq testi yalnız FLATBED maşınları işlədir (başqa testlərdə yoxdur), ona görə
 * əvəzedici axtarışına başqa testlərin TENT maşınları qarışmır.
 */
class TransferAndIncidentIntegrationTest extends IntegrationTestBase {

    private long truckOfType(String type, double lat, double lon) {
        int n = next();
        String year = LocalDate.now().plusYears(1).toString();
        ObjectNode t = obj().put("plate", "99-IT-" + n).put("type", type)
                .put("capacityTons", 20).put("costPerKm", 1.5).put("lat", lat).put("lon", lon)
                .put("insuranceExpiry", year).put("techInspectionExpiry", year);
        long id = ok(post("/api/truck", t, STAFF, adminToken())).id();
        ok(put("/api/truck/" + id + "/position", obj().put("lat", lat).put("lon", lon), STAFF, adminToken()));
        return id;
    }

    @Test
    @DisplayName("Diaqnoz: hər maşın üçün niyə uyğun olub-olmadığı göstərilir")
    void diagnoseExplainsEachTruck() {
        long fits = newTruck(41.36, 48.51);
        newDriver(fits);
        long order = newOrder(41.37, 48.52, 41.42, 48.43);

        JsonNode list = ok(get("/api/order/" + order + "/dispatch/diagnose", STAFF, adminToken())).data();
        assertThat(list.isArray()).isTrue();
        JsonNode mine = null;
        for (JsonNode d : list) {
            if (d.path("truckId").asLong() == fits) mine = d;
        }
        assertThat(mine).isNotNull();
        assertThat(mine.path("suitable").asBoolean()).isTrue();

        // Ağır yük: tutum kifayət etmir — səbəb yazılır
        long heavy = ok(post("/api/order", orderBody(41.37, 48.52, 41.42, 48.43).put("tons", 30), STAFF, adminToken())).id();
        String why = ok(get("/api/order/" + heavy + "/dispatch/diagnose", STAFF, adminToken())).data().toString();
        assertThat(why).contains("Tutum kifayət deyil");

        assertThat(get("/api/order/999999/dispatch/diagnose", STAFF, adminToken()).status()).isEqualTo(404);
    }

    @Test
    @DisplayName("Sürücü hovuzdan sifarişi özü götürür; ikinci dəfə və məşğul maşınla götürmək olmur")
    void driverClaimsFromPool() {
        long truckA = newTruck(41.38, 48.55);
        String driverA = driverLogin(newDriver(truckA), "654321");
        long truckB = newTruck(41.39, 48.56);
        String driverB = driverLogin(newDriver(truckB), "654321");

        long order = newOrder(41.385, 48.555, 41.45, 48.40);
        ok(post("/api/driver/orders/" + order + "/accept", null, DRIVER, driverA));
        assertThat(orderStatus(order)).isEqualTo("TRUCK_ASSIGNED");
        assertThat(truckStatus(truckA)).isEqualTo("BUSY");

        // Artıq götürülüb
        assertThat(post("/api/driver/orders/" + order + "/accept", null, DRIVER, driverB).status()).isEqualTo(409);

        // A-nın maşını məşğuldur: başqa sifarişi götürə bilməz
        long second = newOrder(41.386, 48.556, 41.46, 48.41);
        assertThat(post("/api/driver/orders/" + second + "/accept", null, DRIVER, driverA).status()).isEqualTo(409);
        assertThat(orderStatus(second)).isEqualTo("CREATED");

        // Tutumu çatmayan yük: 422
        long heavy = ok(post("/api/order", orderBody(41.386, 48.556, 41.46, 48.41).put("tons", 30), STAFF, adminToken())).id();
        assertThat(post("/api/driver/orders/" + heavy + "/accept", null, DRIVER, driverB).status()).isIn(403, 422);
    }

    @Test
    @DisplayName("Reys başqa maşına ötürülür: köhnə maşın texniki xidmətə keçir; səhv sorğular rədd olunur")
    void transferMovesTripToAnotherTruck() {
        long first = newTruck(41.40, 48.60);
        newDriver(first);
        long second = newTruck(41.41, 48.61);
        newDriver(second);
        long busy = newTruck(41.42, 48.62);
        newDriver(busy);

        long order = newOrder(41.401, 48.601, 41.48, 48.45);
        ok(post("/api/order/" + order + "/assign", obj().put("truckId", first), STAFF, adminToken()));
        long other = newOrder(41.421, 48.621, 41.49, 48.46);
        ok(post("/api/order/" + other + "/assign", obj().put("truckId", busy), STAFF, adminToken()));

        String path = "/api/order/" + order + "/transfer";
        assertThat(post(path, obj(), STAFF, adminToken()).status()).isEqualTo(400);                       // truckId yoxdur
        assertThat(post(path, obj().put("truckId", first), STAFF, adminToken()).status()).isEqualTo(400);  // eyni maşın
        assertThat(post(path, obj().put("truckId", busy), STAFF, adminToken()).status()).isEqualTo(409);   // məşğul

        JsonNode a = ok(post(path, obj().put("truckId", second).put("outOfService", true).put("reason", "Qəza"),
                STAFF, adminToken())).data();
        assertThat(a.path("truckId").asLong()).isEqualTo(second);
        assertThat(truckStatus(first)).isEqualTo("MAINTENANCE");
        assertThat(truckStatus(second)).isEqualTo("BUSY");
        assertThat(orderStatus(order)).isEqualTo("TRUCK_ASSIGNED");

        // Yenidən ötürmə: köhnə maşın sadəcə boşalır (texniki xidmət seçilməyib)
        long third = newTruck(41.43, 48.63);
        newDriver(third);
        ok(post(path, obj().put("truckId", third), STAFF, adminToken()));
        assertThat(truckStatus(second)).isEqualTo("FREE");

        String events = ok(get("/api/order/" + order + "/events", STAFF, adminToken())).data().toString();
        assertThat(events).contains("TRANSFERRED", "Qəza");

        // Bağlı (yaradılmış, təyinatsız) sifarişi ötürmək olmaz
        long fresh = newOrder(41.402, 48.602, 41.48, 48.45);
        assertThat(post("/api/order/" + fresh + "/transfer", obj().put("truckId", second), STAFF, adminToken()).status())
                .isEqualTo(409);
    }

    @Test
    @DisplayName("Boş maşın yoxdursa nasazlıq gözləyir; dispetçer əvəzedicini əllə seçir, sonra o da ötürülə bilər")
    void incidentWaitsThenDispatcherPicksReplacement() {
        long broken = truckOfType("FLATBED", 41.50, 48.70);
        String driverA = driverLogin(newDriver(broken), "654321");

        long order = ok(post("/api/order", orderBody(41.501, 48.701, 41.55, 48.40).put("cargoType", "CONTAINER"),
                STAFF, adminToken())).id();
        ok(post("/api/order/" + order + "/assign", obj().put("truckId", broken), STAFF, adminToken()));

        // Əvəzedici reys deyil: yük götürmə tələb olunmur
        assertThat(post("/api/driver/orders/" + order + "/pickup", null, DRIVER, driverA).status()).isEqualTo(409);
        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driverA));

        // Koordinatsız bildiriş: maşının mövqeyi götürülür; başqa FLATBED yoxdur → gözləyir
        JsonNode inc = ok(post("/api/driver/orders/" + order + "/breakdown", obj().put("type", "ENGINE"),
                DRIVER, driverA)).data();
        long incidentId = inc.path("id").asLong();
        assertThat(inc.path("status").asText()).isEqualTo("AWAITING_TRUCK");
        assertThat(orderStatus(order)).isEqualTo("BREAKDOWN");

        // Siyahı və detal
        String awaiting = ok(get("/api/incident?status=AWAITING_TRUCK", STAFF, adminToken())).data().toString();
        assertThat(awaiting).contains("\"id\":" + incidentId);
        assertThat(ok(get("/api/incident/" + incidentId, STAFF, adminToken())).data().path("orderId").asLong()).isEqualTo(order);

        // Dispetçer əllə seçir: məşğul / uyğunsuz maşın olmaz
        long tent = newTruck(41.51, 48.71);
        newDriver(tent);
        assertThat(post("/api/incident/" + incidentId + "/assign", obj().put("truckId", tent), STAFF, adminToken()).status())
                .isEqualTo(422);
        long rescue = truckOfType("FLATBED", 41.52, 48.72);
        String driverB = driverLogin(newDriver(rescue), "654321");
        // Planlaşdırıcı (30 san.) bu arada maşını özü təyin edə bilər: onda 409 gəlir, nəticə eynidir
        Resp manual = post("/api/incident/" + incidentId + "/assign", obj().put("truckId", rescue), STAFF, adminToken());
        assertThat(manual.status()).isIn(200, 409);
        JsonNode assigned = ok(get("/api/incident/" + incidentId, STAFF, adminToken())).data();
        assertThat(assigned.path("status").asText()).isEqualTo("REPLACEMENT_ASSIGNED");
        assertThat(assigned.path("replacementTruckId").asLong()).isEqualTo(rescue);
        assertThat(truckStatus(rescue)).isEqualTo("BUSY");
        // İkinci dəfə təyin etmək olmaz
        assertThat(post("/api/incident/" + incidentId + "/assign", obj().put("truckId", rescue), STAFF, adminToken()).status())
                .isEqualTo(409);

        // Əvəzedici reys başqa FLATBED-ə ötürülür: yeni maşın da əvvəl nasazlıq nöqtəsinə getməlidir
        long rescue2 = truckOfType("FLATBED", 41.53, 48.73);
        String driverC = driverLogin(newDriver(rescue2), "654321");
        ok(post("/api/order/" + order + "/transfer", obj().put("truckId", rescue2), STAFF, adminToken()));
        assertThat(truckStatus(rescue)).isEqualTo("FREE");
        // Köhnə əvəzedici sürücü artıq yükü götürə bilməz
        assertThat(post("/api/driver/orders/" + order + "/pickup", null, DRIVER, driverB).status()).isEqualTo(403);

        // Yeni əvəzedici də xarab olur: köhnə nasazlıq bağlanır, yük həmin nöqtədə qalır, boş FLATBED var (rescue)
        JsonNode again = ok(post("/api/driver/orders/" + order + "/breakdown", obj().put("type", "TIRES"),
                DRIVER, driverC)).data();
        assertThat(again.path("id").asLong()).isNotEqualTo(incidentId);
        assertThat(ok(get("/api/incident/" + incidentId, STAFF, adminToken())).data().path("status").asText()).isEqualTo("CLOSED");
        assertThat(again.path("status").asText()).isEqualTo("REPLACEMENT_ASSIGNED");
        assertThat(again.path("replacementTruckId").asLong()).isEqualTo(rescue);

        // Yük götürülür (bir dəfə)
        ok(post("/api/driver/orders/" + order + "/pickup", null, DRIVER, driverB));
        assertThat(post("/api/driver/orders/" + order + "/pickup", null, DRIVER, driverB).status()).isEqualTo(409);

        assertThat(post("/api/incident/999999/assign", obj().put("truckId", rescue), STAFF, adminToken()).status())
                .isEqualTo(404);
    }
}
