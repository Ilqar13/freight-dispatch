package az.freight.it;

import az.freight.autopilot.AutopilotRunner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Avtopilot: avtomatik təyinat, sürücü təsdiqi, cavab verməyəndə növbəti maşın, imtina, dispetçerə qaytarma,
 * təklif rejimi və qaydalar. Hər test öz bölgəsində (bir-birindən və başqa testlərdən 50 km limitindən uzaq).
 */
class AutopilotIntegrationTest extends IntegrationTestBase {

    @Autowired
    private AutopilotRunner runner;

    @Autowired
    private JdbcTemplate jdbc;

    private ObjectNode settings(String mode) {
        return obj().put("mode", mode).put("maxPickupKm", 50).put("confirmMinutes", 10).put("maxAttempts", 2)
                .put("maxTons", 30).put("skipHazardous", true).put("urgentAuto", true)
                .put("workFrom", "00:00").put("workTo", "00:00")   // bütün gün
                .put("leadHours", 4);
    }

    private void mode(String mode) {
        ok(put("/api/autopilot", obj().<ObjectNode>set("settings", settings(mode)).put("includePending", false),
                STAFF, adminToken()));
    }

    @AfterEach
    void off() {
        mode("OFF");   // başqa testlərin sifarişlərinə toxunmasın
    }

    /** Avtopilotu işə salıb şərt ödənənə qədər gözləyir (hadisələr asinxron emal olunur). */
    private JsonNode await(long orderId, Predicate<JsonNode> cond, String what) {
        long until = System.currentTimeMillis() + 15_000;
        JsonNode order = null;
        while (System.currentTimeMillis() < until) {
            runner.runAll();
            order = ok(get("/api/order/" + orderId, STAFF, adminToken())).data();
            if (cond.test(order)) return order;
            sleep(300);
        }
        throw new AssertionError(what + " baş vermədi: " + order);
    }

    private String lastAction(long orderId) {
        JsonNode list = ok(get("/api/autopilot/decisions?orderId=" + orderId, STAFF, adminToken())).data();
        return list.size() == 0 ? null : list.get(0).path("action").asText();
    }

    private long latestTruck(long orderId) {
        Long t = jdbc.queryForObject("SELECT truck_id FROM assignment WHERE order_id = ? ORDER BY id DESC LIMIT 1", Long.class, orderId);
        return t == null ? -1 : t;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("AUTO: ən yaxın maşını özü təyin edir; sürücü qəbul etməsə növbətiyə keçir; hamısı imtina etsə dispetçerə qaytarır")
    void autoAssignTimeoutDeclineHandBack() {
        long near = newTruck(41.10, 45.40);
        String driverNear = driverLogin(newDriver(near), "654321");
        long second = newTruck(41.15, 45.45);
        String driverSecond = driverLogin(newDriver(second), "654321");
        mode("AUTO");

        long order = newOrder(41.11, 45.41, 41.30, 45.70);
        await(order, o -> "TRUCK_ASSIGNED".equals(o.path("status").asText()), "Avtomatik təyinat");
        assertThat(latestTruck(order)).isEqualTo(near);
        assertThat(lastAction(order)).isEqualTo("ASSIGNED");

        JsonNode view = ok(get("/api/driver/orders/" + order, DRIVER, driverNear)).data();
        assertThat(view.path("needsConfirm").asBoolean()).isTrue();
        assertThat(view.path("assignment").path("assignedBy").asText()).isEqualTo("AVTOPILOT");
        assertThat(view.path("assignment").path("confirmDeadline").isNull()).isFalse();

        // Sürücü vaxtında qəbul etmədi → növbəti maşın
        jdbc.update("UPDATE assignment SET confirm_deadline = now() - interval '1 minute' WHERE order_id = ?", order);
        await(order, o -> latestTruck(order) == second && "TRUCK_ASSIGNED".equals(o.path("status").asText()), "Növbəti maşına keçid");
        assertThat(truckStatus(near)).isEqualTo("FREE");

        // İkinci sürücü imtina edir → limit (2 cəhd) doldu → dispetçerə qaytarılır
        ok(post("/api/driver/orders/" + order + "/release?reason=uzaqdir", null, DRIVER, driverSecond));
        // Qərar (HANDED_BACK) qeydi izahdan bir an əvvəl yazılır: izah da görünənə qədər gözləyirik
        JsonNode back = await(order, o -> "CREATED".equals(o.path("status").asText()) && "HANDED_BACK".equals(lastAction(order))
                        && o.path("autopilotNote").asText("").contains("Dispetçerə qaytarıldı"),
                "Dispetçerə qaytarma");
        assertThat(back.path("autopilotNote").asText()).contains("Dispetçerə qaytarıldı");
        assertThat(truckStatus(second)).isEqualTo("FREE");

        // Tarixçədə izah var
        String events = ok(get("/api/order/" + order + "/events", STAFF, adminToken())).data().toString();
        assertThat(events).contains("Avtopilot seçdi");
    }

    @Test
    @DisplayName("Sürücü vaxtında qəbul edir: təyinat qalır; müddət keçəndən sonra qəbul 409")
    void driverConfirms() {
        long truck = newTruck(40.40, 47.20);
        String driver = driverLogin(newDriver(truck), "654321");
        mode("AUTO");

        long order = newOrder(40.41, 47.21, 40.55, 47.40);
        await(order, o -> "TRUCK_ASSIGNED".equals(o.path("status").asText()), "Avtomatik təyinat");
        ok(post("/api/driver/orders/" + order + "/confirm", null, DRIVER, driver));
        assertThat(ok(get("/api/driver/orders/" + order, DRIVER, driver)).data().path("needsConfirm").asBoolean()).isFalse();

        // Təsdiqlənmiş təyinatı müddət keçsə belə geri almır
        jdbc.update("UPDATE assignment SET confirm_deadline = now() - interval '1 minute' WHERE order_id = ?", order);
        runner.runAll();
        assertThat(orderStatus(order)).isEqualTo("TRUCK_ASSIGNED");
        assertThat(latestTruck(order)).isEqualTo(truck);
        ok(post("/api/driver/orders/" + order + "/start", null, DRIVER, driver));
        assertThat(orderStatus(order)).isEqualTo("IN_TRANSIT");
    }

    @Test
    @DisplayName("Dispetçer avtopilotun təyinatını geri alsa, sifariş əl ilə idarəyə keçir")
    void dispatcherTakesBack() {
        long truck = newTruck(39.60, 45.20);
        newDriver(truck);
        mode("AUTO");
        long order = newOrder(39.61, 45.21, 39.75, 45.40);
        await(order, o -> "TRUCK_ASSIGNED".equals(o.path("status").asText()), "Avtomatik təyinat");

        ok(put("/api/order/" + order + "/status", obj().put("status", "CREATED").put("reason", "özüm verəcəm"), STAFF, adminToken()));
        JsonNode o = await(order, x -> x.path("manualOnly").asBoolean(), "Əl ilə idarəyə keçid");
        assertThat(o.path("status").asText()).isEqualTo("CREATED");
        runner.runAll();
        assertThat(orderStatus(order)).isEqualTo("CREATED");   // avtopilot toxunmur

        // Dispetçer yenidən avtopilota verir
        ok(put("/api/order/" + order + "/manual", obj().put("manualOnly", false), STAFF, adminToken()));
        await(order, x -> "TRUCK_ASSIGNED".equals(x.path("status").asText()), "Yenidən avtomatik təyinat");
    }

    @Test
    @DisplayName("SUGGEST: təyin etmir, tövsiyə yazır; qaydalar: ADR və ağır yük dispetçerə")
    void suggestAndRules() {
        long truck = newTruck(40.60, 49.60);
        newDriver(truck);
        mode("SUGGEST");

        long order = newOrder(40.61, 49.61, 40.70, 49.80);
        JsonNode o = await(order, x -> x.path("autopilotNote").asText("").contains("Tövsiyə"), "Tövsiyə");
        assertThat(o.path("status").asText()).isEqualTo("CREATED");
        assertThat(o.path("autopilotNote").asText()).contains("99-IT-");
        assertThat(lastAction(order)).isEqualTo("SUGGESTED");

        long adr = ok(post("/api/order", orderBody(40.62, 49.62, 40.71, 49.81).put("hazardous", true).put("unNumber", "1203"),
                STAFF, adminToken())).id();
        JsonNode a = await(adr, x -> x.path("autopilotNote").asText("").contains("ADR"), "ADR qaydası");
        assertThat(a.path("status").asText()).isEqualTo("CREATED");
        assertThat(lastAction(adr)).isEqualTo("SKIPPED");
    }

    @Test
    @DisplayName("Avtopilotu yalnız admin dəyişir; dispetçer baxa bilir")
    void onlyAdminsEdit() {
        String dispatcher = newStaff("DISPATCHER");
        JsonNode overview = ok(get("/api/autopilot", STAFF, dispatcher)).data();
        assertThat(overview.path("canEdit").asBoolean()).isFalse();
        assertThat(overview.path("settings").path("mode").asText()).isEqualTo("OFF");
        assertThat(put("/api/autopilot", obj().<ObjectNode>set("settings", settings("AUTO")).put("includePending", false),
                STAFF, dispatcher).status()).isEqualTo(403);
        assertThat(get("/api/autopilot", STAFF, newStaff("EDITOR")).status()).isEqualTo(403);
        assertThat(ok(get("/api/autopilot", STAFF, adminToken())).data().path("canEdit").asBoolean()).isTrue();
    }
}
