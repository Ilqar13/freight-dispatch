package az.freight.it;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.support.SupportService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Canlı dəstək: növbə, operatora paylama, yazışma (mətn, şəkil, səs), ötürmə, bağlama, avtomatik işlər, qiymət yoxlaması. */
class SupportIntegrationTest extends IntegrationTestBase {

    @Autowired
    private SupportService support;
    @Autowired
    private JdbcTemplate jdbc;

    /** Testlər bir-birinə təsir etməsin: əvvəlki açıq müraciətlər bağlı, operatorlar fasilədə. */
    @BeforeEach
    void isolate() {
        jdbc.update("UPDATE support_ticket SET status = 'CLOSED', closed_at = now() WHERE status <> 'CLOSED'");
        jdbc.update("UPDATE support_operator SET available = false");
    }

    private long staffId(String token) {
        return ok(get("/api/staff/me", STAFF, token)).id();
    }

    /** Yeni dispetçer, admin onu operator edir. */
    private String operator() {
        String token = newStaff("DISPATCHER");
        JsonNode list = ok(put("/api/support/operators/" + staffId(token), obj().put("operator", true), STAFF, adminToken())).data();
        assertThat(list.toString()).contains("\"staffId\":" + staffId(token) + ",");
        return token;
    }

    private JsonNode staffTicket(long id, String token) {
        return ok(get("/api/support/" + id, STAFF, token)).data();
    }

    private JsonNode await(long id, String token, Predicate<JsonNode> done) {
        long until = System.currentTimeMillis() + 10_000;
        while (true) {
            JsonNode t = staffTicket(id, token);
            if (done.test(t)) return t;
            if (System.currentTimeMillis() > until) throw new AssertionError("Gözlənilən vəziyyət gəlmədi: " + t);
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private static JsonNode last(JsonNode ticket) {
        JsonNode m = ticket.path("messages");
        return m.get(m.size() - 1);
    }

    @Test
    @DisplayName("Növbə → operator boşalanda ona düşür → yazışma (mətn, şəkil, səs) → başqa operator götürür → bağlanır")
    void queueChatTakeoverAndClose() {
        String op = operator();
        String customer = activeCustomer();
        String stranger = activeCustomer();
        long order = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, customer)).id();
        assertThat(put("/api/support/operators/" + staffId(op), obj().put("operator", false), STAFF, op).status()).isEqualTo(403);

        JsonNode presence = ok(post("/api/support/presence", null, STAFF, op)).data();
        assertThat(presence.path("operator").asBoolean()).isTrue();
        assertThat(presence.path("available").asBoolean()).isFalse();

        // Boş operator yoxdur: növbə
        JsonNode t = ok(post("/api/customer/support", obj().put("topic", "PRICE").put("orderId", order)
                .put("summary", "Qiymət çox bahadır, endirim istəyirəm"), CUSTOMER, customer)).data();
        long id = t.path("id").asLong();
        assertThat(t.path("status").asText()).isEqualTo("WAITING");
        assertThat(t.path("queuePosition").asInt()).isEqualTo(1);
        assertThat(t.path("operatorsOnline").asBoolean()).isFalse();
        assertThat(t.path("messages").get(0).path("sender").asText()).isEqualTo("CUSTOMER");
        assertThat(post("/api/customer/support", obj().put("topic", "OTHER").put("summary", "x"), CUSTOMER, stranger).status()).isEqualTo(400);
        assertThat(post("/api/customer/support", obj().put("topic", "PRICE").put("orderId", order).put("summary", "x"), CUSTOMER, stranger)
                .status()).isEqualTo(404);
        awaitNotification("staff", STAFF, adminToken(), n -> "SUPPORT".equals(n.path("kind").asText()));
        // İkinci dəfə: eyni açıq müraciət
        assertThat(ok(post("/api/customer/support", obj().put("topic", "DELIVERY").put("summary", "y"), CUSTOMER, customer)).data()
                .path("id").asLong()).isEqualTo(id);
        assertThat(ok(get("/api/customer/support/current", CUSTOMER, customer)).data().path("id").asLong()).isEqualTo(id);
        assertThat(ok(get("/api/support/summary", STAFF, op)).data().path("waiting").asLong()).isEqualTo(1);

        // Operator "Boşam": müraciət ona düşür
        presence = ok(put("/api/support/availability", obj().put("available", true), STAFF, op)).data();
        assertThat(presence.path("activeTicketId").asLong()).isEqualTo(id);
        JsonNode c = ok(get("/api/customer/support/" + id, CUSTOMER, customer)).data();
        assertThat(c.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(c.path("operatorName").asText()).startsWith("Test DISPATCHER");
        assertThat(get("/api/customer/support/" + id, CUSTOMER, stranger).status()).isEqualTo(404);
        JsonNode rows = ok(get("/api/support", STAFF, op)).data();
        assertThat(rows.get(0).path("id").asLong()).isEqualTo(id);
        assertThat(rows.get(0).path("mine").asBoolean()).isTrue();
        assertThat(ok(get("/api/support/operators", STAFF, adminToken())).data().toString()).contains("\"state\":\"BUSY\"");

        // Yazışma: müştəri yazır → operatorda oxunmamış; operator oxuyur
        ok(post("/api/customer/support/" + id + "/messages", obj().put("text", "400 AZN olarsa razıyam"), CUSTOMER, customer));
        JsonNode s = staffTicket(id, op);
        assertThat(s.path("unread").asLong()).isPositive();
        assertThat(s.path("orderNo").asText()).isNotBlank();
        assertThat(s.path("customerPhone").asText()).startsWith("+99470");
        ok(post("/api/support/" + id + "/seen", obj().put("lastId", last(s).path("id").asLong()), STAFF, op));
        assertThat(ok(get("/api/support/summary", STAFF, op)).data().path("unread").asLong()).isZero();

        // Müştəri söhbətdə deyil: operatorun cavabı bildiriş olur
        jdbc.update("UPDATE support_ticket SET customer_active_at = now() - interval '5 minutes' WHERE id = ?", id);
        ok(post("/api/support/" + id + "/messages", obj().put("text", "Yoxlayıram, bir dəqiqə"), STAFF, op));
        awaitNotification("customer", CUSTOMER, customer, n -> "SUPPORT".equals(n.path("kind").asText()));

        // Şəkil və səs
        JsonNode withImage = ok(multipart("/api/customer/support/" + id + "/images", CUSTOMER, customer,
                new Part("image", "zərər.png", "image/png", png()), Part.text("text", "Budur"))).data();
        long imageId = last(withImage).path("imageId").asLong();
        assertThat(last(withImage).path("body").asText()).isEqualTo("Budur");
        assertThat(download("/api/customer/support/" + id + "/images/" + imageId, CUSTOMER, customer).body()).isEqualTo(png());
        assertThat(download("/api/support/" + id + "/images/" + imageId, STAFF, op).status()).isEqualTo(200);
        assertThat(download("/api/customer/support/" + id + "/images/" + imageId, CUSTOMER, stranger).status()).isEqualTo(404);
        assertThat(download("/api/customer/support/" + id + "/videos/" + imageId, CUSTOMER, customer).status()).isEqualTo(404);
        assertThat(multipart("/api/customer/support/" + id + "/videos", CUSTOMER, customer,
                new Part("video", "x.mp4", "video/mp4", png())).status()).isEqualTo(415);

        JsonNode withVoice = ok(multipart("/api/support/" + id + "/voices", STAFF, op, new Part("audio", "voice.wav", "audio/wav", wav(1.0)))).data();
        JsonNode voice = last(withVoice).path("voice");
        assertThat(voice.path("seconds").asDouble()).isEqualTo(1.0);
        assertThat(voice.path("peaks").asText().split(",")).hasSize(32);
        assertThat(voice.path("transcriptStatus").asText()).isIn("OFF", "PENDING");   // testdə adətən səs tanıma yoxdur
        Bytes audio = download("/api/customer/support/" + id + "/voices/" + voice.path("id").asLong(), CUSTOMER, customer);
        assertThat(audio.contentType()).startsWith("audio/wav");

        // Operator söhbətdə qiyməti dəyişir: müştəri yazışmada görür
        JsonNode priced = ok(put("/api/support/" + id + "/price", obj().put("price", 400), STAFF, op)).data();
        assertThat(priced.path("price").asDouble()).isEqualTo(400);
        assertThat(last(ok(get("/api/customer/support/" + id, CUSTOMER, customer)).data()).path("body").asText()).contains("400");

        // Başqası: götürmədən yaza bilməz; takeover ilə götürür
        assertThat(post("/api/support/" + id + "/messages", obj().put("text", "salam"), STAFF, adminToken()).status()).isEqualTo(409);
        assertThat(post("/api/support/" + id + "/accept", null, STAFF, adminToken()).status()).isEqualTo(409);
        JsonNode taken = ok(post("/api/support/" + id + "/accept?takeover=true", null, STAFF, adminToken())).data();
        assertThat(taken.path("mine").asBoolean()).isTrue();
        assertThat(ok(post("/api/support/presence", null, STAFF, op)).data().path("activeTicketId").isNull()).isTrue();

        // Bağlama: nəticəsiz olmaz; müştəri nəticəni görür, sonra yaza bilməz
        assertThat(post("/api/support/" + id + "/close", obj().put("resolution", " "), STAFF, adminToken()).status()).isEqualTo(400);
        JsonNode closed = ok(post("/api/support/" + id + "/close", obj().put("resolution", "Qiymət 400 AZN razılaşdırıldı"), STAFF, adminToken())).data();
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("priceCheck").isNull()).isTrue();   // operator qiyməti özü yazıb
        JsonNode current = ok(get("/api/customer/support/current", CUSTOMER, customer)).data();
        assertThat(current.path("status").asText()).isEqualTo("CLOSED");
        assertThat(last(current).path("body").asText()).contains("Nəticə");
        ok(post("/api/customer/support/" + id + "/seen", obj().put("lastId", last(current).path("id").asLong()).put("active", true), CUSTOMER, customer));
        assertThat(ok(get("/api/customer/support/current", CUSTOMER, customer)).data().isNull()).isTrue();
        assertThat(post("/api/customer/support/" + id + "/messages", obj().put("text", "?"), CUSTOMER, customer).status()).isEqualTo(409);
        assertThat(ok(get("/api/support?closed=true", STAFF, op)).data().toString()).contains("\"id\":" + id + ",");
    }

    @Test
    @DisplayName("Susan operator fasiləyə keçir, susan müştərinin söhbəti bağlanır, qiymət razılaşması təsdiqə düşür")
    void silentOperatorIdleCustomerAndPriceReview() {
        String op = operator();
        String customer = activeCustomer();
        long order = ok(post("/api/customer/orders", orderBody(40.40, 49.85, 40.50, 49.95), CUSTOMER, customer)).id();
        ok(put("/api/support/availability", obj().put("available", true), STAFF, op));

        long id = ok(post("/api/customer/support", obj().put("topic", "PRICE").put("orderId", order).put("summary", "Endirim olar?"),
                CUSTOMER, customer)).data().path("id").asLong();
        assertThat(staffTicket(id, op).path("mine").asBoolean()).isTrue();

        // Operator 3 dəqiqədən çox cavab yazmadı
        jdbc.update("UPDATE support_ticket SET assigned_at = now() - interval '10 minutes' WHERE id = ?", id);
        assertThat(support.releaseSilent()).isPositive();
        assertThat(staffTicket(id, op).path("status").asText()).isEqualTo("WAITING");
        JsonNode p = ok(post("/api/support/presence", null, STAFF, op)).data();
        assertThat(p.path("available").asBoolean()).isFalse();

        // Yenidən "Boşam": müraciət qayıdır; operator yazır, müştəri susur → avtomatik bağlanır
        ok(put("/api/support/availability", obj().put("available", true), STAFF, op));
        ok(post("/api/support/" + id + "/messages", obj().put("text", "350 AZN edə bilərik"), STAFF, op));
        ok(put("/api/support/" + id + "/auto-close", obj().put("enabled", false), STAFF, op));
        jdbc.update("UPDATE support_message SET created_at = now() - interval '1 hour' WHERE ticket_id = ?", id);
        jdbc.update("UPDATE support_ticket SET customer_active_at = now() - interval '1 hour' WHERE id = ?", id);
        support.closeIdle();
        assertThat(staffTicket(id, op).path("status").asText()).isEqualTo("ACTIVE");   // "Müştəri gözləsin"
        ok(put("/api/support/" + id + "/auto-close", obj().put("enabled", true), STAFF, op));
        jdbc.update("UPDATE support_message SET created_at = now() - interval '1 hour' WHERE ticket_id = ?", id);
        assertThat(support.closeIdle()).isPositive();
        JsonNode closed = staffTicket(id, op);
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("closedBy").asText()).isEqualTo("SYSTEM");

        // Köməkçi (AI) testdə qoşulmayıb: qiyməti insan təsdiqləyir
        JsonNode review = await(id, op, x -> "REVIEW".equals(x.path("priceCheck").path("status").asText()));
        assertThat(review.path("priceCheck").path("note").asText()).isNotBlank();
        String decide = "/api/support/" + id + "/price-decision";
        assertThat(post(decide, obj().put("action", "REVERT"), STAFF, op).status()).isEqualTo(409);
        assertThat(post(decide, obj().put("action", "APPROVE"), STAFF, op).status()).isEqualTo(400);
        JsonNode approved = ok(post(decide, obj().put("action", "APPROVE").put("price", 350), STAFF, op)).data();
        assertThat(approved.path("priceCheck").path("status").asText()).isEqualTo("APPROVED");
        assertThat(ok(get("/api/order/" + order, STAFF, adminToken())).data().path("price").asDouble()).isEqualTo(350);
        assertThat(post(decide, obj().put("action", "DISMISS"), STAFF, op).status()).isEqualTo(409);
    }
}
