package az.freight.support;

import az.freight.entity.Order;
import az.freight.enums.PaymentStatus;
import az.freight.exception.ApiException;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import az.freight.media.MediaStore;
import az.freight.payment.PaymentService;
import az.freight.repository.OrderRepository;
import az.freight.service.AssistantService;
import az.freight.service.SpeechService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Canlı dəstəyin fon işləri (tranzaksiya uğurla bitəndən sonra başlayır, cavabı gözlətmir):
 * səs mesajının mətnə çevrilməsi və bağlanmış qiymət müraciətində razılaşdırılmış qiymətin yoxlanması.
 */
@Component
public class SupportAsync {

    private static final Logger log = LoggerFactory.getLogger(SupportAsync.class);
    /** Bu qədər əmin olanda AI qiyməti özü yazır, az olanda insan təsdiqləyir. */
    static final double APPLY_CONFIDENCE = 0.85;

    static final String PRICE_PROMPT = """
            Sən yükdaşıma şirkətinin mühasibat köməkçisisən. Aşağıda müştəri ilə operatorun canlı dəstək yazışmasıdır.
            Yazışmada sifarişin YEKUN qiyməti barədə hər iki tərəf açıq razılaşıbmı? Yalnız operatorun təklif etdiyi və müştərinin
            qəbul etdiyi (və ya əksinə) məbləğ razılaşma sayılır. Təklif, sual, ehtimal razılaşma deyil.
            Yalnız JSON qaytar, başqa heç nə yazma:
            {"agreed": true|false, "price": rəqəm və ya null, "confidence": 0-1 arası, "note": "qısa əsas, Azərbaycan dilində"}""";

    private final SupportTicketRepository tickets;
    private final SupportMessageRepository messages;
    private final OrderRepository orders;
    private final MediaStore media;
    private final SpeechService speech;
    private final PaymentService payments;
    private final ObjectProvider<AssistantService> assistant;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final ExecutorService exec = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "support-async");
        t.setDaemon(true);
        return t;
    });

    public SupportAsync(SupportTicketRepository tickets, SupportMessageRepository messages, OrderRepository orders, MediaStore media,
                        SpeechService speech, PaymentService payments, ObjectProvider<AssistantService> assistant, ObjectMapper json,
                        PlatformTransactionManager txManager) {
        this.tickets = tickets;
        this.messages = messages;
        this.orders = orders;
        this.media = media;
        this.speech = speech;
        this.payments = payments;
        this.assistant = assistant;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
    }

    @PreDestroy
    void stop() {
        exec.shutdownNow();
    }

    public boolean speechEnabled() {
        return speech.enabled();
    }

    // ------------------------------------------------------------------ səs → mətn

    public void transcribeLater(long messageId, String who) {
        if (!speech.enabled()) return;
        afterCommit(() -> exec.execute(() -> transcribe(messageId, who)));
    }

    void transcribe(long messageId, String who) {
        SupportMessage m = messages.findById(messageId).orElse(null);
        if (m == null || m.getMediaId() == null) return;
        String text = null;
        String status;
        try {
            text = speech.transcribe(who, media.read(media.get(m.getMediaId())), "voice.wav");
            status = "DONE";
        } catch (ApiException e) {
            status = e.status().value() == 422 ? "EMPTY" : "FAILED";
        } catch (RuntimeException e) {
            log.warn("Səs mesajı #{} mətnə çevrilmədi: {}", messageId, e.getMessage());
            status = "FAILED";
        }
        String t = text == null ? null : text.length() > 2000 ? text.substring(0, 2000) : text;
        String s = status;
        tx.executeWithoutResult(x -> messages.findById(messageId).ifPresent(msg -> {
            msg.setTranscript(t);
            msg.setTranscriptStatus(s);
            LiveFeed.record(new LiveChange("SUPPORT", msg.getTicketId(), null, null, customerOf(msg.getTicketId()), null, "UPDATED"));
        }));
    }

    // ------------------------------------------------------------------ qiymət razılaşması

    public void checkPriceLater(long ticketId) {
        afterCommit(() -> exec.execute(() -> checkPrice(ticketId)));
    }

    /** Nəticə: APPLIED (AI qiyməti yazdı), REVIEW (insan təsdiqləsin), DISMISSED (razılaşma yoxdur / qiymət eynidir). */
    void checkPrice(long ticketId) {
        Snapshot snap = tx.execute(x -> snapshot(ticketId));
        if (snap == null) return;
        AssistantService ai = assistant.getIfAvailable();
        if (ai == null || !ai.configured()) {
            finish(ticketId, "REVIEW", snap.price(), null, "Yazışmada qiymət razılaşdırılıbsa, təsdiqləyin");
            return;
        }
        Verdict v;
        try {
            v = parse(ai.complete(PRICE_PROMPT, snap.transcript()));
        } catch (RuntimeException e) {
            log.warn("Müraciət #{}: qiymət yoxlanmadı ({})", ticketId, e.getMessage());
            finish(ticketId, "REVIEW", snap.price(), null, "AI yazışmanı yoxlaya bilmədi, qiyməti özünüz təsdiqləyin");
            return;
        }
        if (v == null) {
            finish(ticketId, "REVIEW", snap.price(), null, "AI-ın cavabı anlaşılmadı, qiyməti özünüz təsdiqləyin");
            return;
        }
        if (!v.agreed() || v.price() == null || !(v.price() > 0)) {
            finish(ticketId, "DISMISSED", snap.price(), null, v.note());
            return;
        }
        if (snap.price() != null && Math.abs(v.price() - snap.price()) < 0.01) {
            finish(ticketId, "DISMISSED", snap.price(), v.price(), v.note());
            return;
        }
        if (v.confidence() >= APPLY_CONFIDENCE && !snap.paid()) {
            try {
                tx.executeWithoutResult(x -> {
                    payments.setPrice(snap.orderId(), v.price(), "AI: canlı dəstəkdə razılaşdırılıb", "AI");
                    update(ticketId, "APPLIED", snap.price(), v.price(), v.note());
                });
                return;
            } catch (RuntimeException e) {
                log.info("Müraciət #{}: AI qiyməti yaza bilmədi ({}), insan təsdiqləyəcək", ticketId, e.getMessage());
            }
        }
        finish(ticketId, "REVIEW", snap.price(), v.price(), v.note());
    }

    record Snapshot(long orderId, Double price, boolean paid, String transcript) { }

    record Verdict(boolean agreed, Double price, double confidence, String note) { }

    private Snapshot snapshot(long ticketId) {
        SupportTicket t = tickets.findById(ticketId).orElse(null);
        if (t == null || t.getOrderId() == null) return null;
        Order o = orders.findById(t.getOrderId()).orElse(null);
        if (o == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append("Sifarişin indiki qiyməti: ").append(o.getPrice() == null ? "yoxdur" : o.getPrice() + " " + o.getCurrency()).append('\n');
        if (t.getSummary() != null) sb.append("Müraciətin səbəbi: ").append(t.getSummary()).append('\n');
        sb.append("Yazışma:\n");
        List<SupportMessage> list = messages.findByTicketIdOrderByIdAsc(ticketId);
        for (SupportMessage m : list.subList(Math.max(0, list.size() - 80), list.size())) {
            String text = m.getBody() != null ? m.getBody() : m.getTranscript();
            if (text == null || SupportMessage.SYSTEM.equals(m.getSender())) continue;
            sb.append(SupportMessage.STAFF.equals(m.getSender()) ? "Operator: " : "Müştəri: ").append(text).append('\n');
        }
        if (t.getResolution() != null) sb.append("Operatorun yazdığı nəticə: ").append(t.getResolution()).append('\n');
        String transcript = sb.length() > 12_000 ? sb.substring(sb.length() - 12_000) : sb.toString();
        return new Snapshot(o.getId(), o.getPrice(), o.getPaymentStatus() == PaymentStatus.PAID, transcript);
    }

    Verdict parse(String text) {
        if (text == null) return null;
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}');
        if (from < 0 || to <= from) return null;
        try {
            JsonNode n = json.readTree(text.substring(from, to + 1));
            JsonNode p = n.path("price");
            Double price = null;   // ?: ilə yazsaq, double/Double qarışığında null unboxing olur (NPE)
            if (p.isNumber()) price = p.asDouble();
            else if (p.isTextual()) price = number(p.asText());
            String note = n.path("note").asText("");
            return new Verdict(n.path("agreed").asBoolean(false), price, n.path("confidence").asDouble(0),
                    note.length() > 450 ? note.substring(0, 450) : note);
        } catch (Exception e) {
            return null;
        }
    }

    private static Double number(String s) {
        try {
            return Double.valueOf(s.replace(',', '.').replaceAll("[^0-9.]", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void finish(long ticketId, String status, Double before, Double after, String note) {
        tx.executeWithoutResult(x -> update(ticketId, status, before, after, note));
    }

    private void update(long ticketId, String status, Double before, Double after, String note) {
        tickets.findForUpdate(ticketId).ifPresent(t -> {
            t.setPriceCheck(status);
            t.setPriceBefore(before);
            t.setPriceAfter(after);
            t.setPriceNote(note == null || note.isBlank() ? null : note.trim().toLowerCase(Locale.ROOT).equals("null") ? null : note.trim());
            LiveFeed.record(new LiveChange("SUPPORT", t.getId(), null, null, t.getCustomerId(), null, "UPDATED"));
        });
    }

    private Long customerOf(long ticketId) {
        return tickets.findById(ticketId).map(SupportTicket::getCustomerId).orElse(null);
    }

    private static void afterCommit(Runnable r) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            r.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                r.run();
            }
        });
    }
}
