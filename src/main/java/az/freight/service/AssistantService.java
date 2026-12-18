package az.freight.service;

import az.freight.dto.AssistantRequest;
import az.freight.dto.AssistantResponse;
import az.freight.dto.OrderDto;
import az.freight.dto.PendingActionDto;
import az.freight.entity.Customer;
import az.freight.exception.ApiException;
import az.freight.service.assistant.AssistantPrompt;
import az.freight.service.assistant.AssistantTools;
import az.freight.service.assistant.ChatThrottle;
import az.freight.service.assistant.LlmClient;
import az.freight.service.assistant.LlmClient.ChatMessage;
import az.freight.service.assistant.LlmClient.LlmTurn;
import az.freight.service.assistant.LlmClient.ToolCall;
import az.freight.service.assistant.LlmClient.ToolOutput;
import az.freight.service.assistant.ToolResult;
import az.freight.service.assistant.ToolSchemas;
import az.freight.service.assistant.TurnContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

/**
 * Müştəri köməkçisi: müştəri sifarişi sərbəst mətnlə yazır, model lazım olan sahələri soruşur, alətlərlə
 * (tool use) layihə hazırlayır; sifariş/ləğv yalnız müştəri serverdə saxlanan layihəni təsdiqləyəndə icra olunur.
 *
 * <p>Bu sinif yalnız alət dövrünü idarə edir. Provayder: {@link LlmClient}, alətlər: {@link AssistantTools},
 * təlimat: {@link AssistantPrompt}, sxemlər: {@link ToolSchemas}. Bean {@code AssistantConfig}-də yaradılır.
 */
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    static final int MAX_TOOL_ROUNDS = 5;
    static final String INCOMPLETE = "Sorğunu tamamlaya bilmədim, zəhmət olmasa bir də yazın.";

    private final LlmClient llm;
    private final boolean configured;
    private final AssistantTools tools;
    private final ChatThrottle throttle;
    private final ArrayNode toolSchemas;
    private final ObjectMapper json;
    private final Duration totalTimeout;
    private final Clock clock;

    public AssistantService(LlmClient llm, boolean configured, AssistantTools tools, ChatThrottle throttle,
                            ObjectMapper json, Duration totalTimeout, Clock clock) {
        this.llm = llm;
        this.configured = configured;
        this.tools = tools;
        this.throttle = throttle;
        this.toolSchemas = ToolSchemas.build(json);
        this.json = json;
        this.totalTimeout = totalTimeout;
        this.clock = clock;
    }

    public AssistantResponse chat(Customer c, AssistantRequest req) {
        if (!configured) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Köməkçi hələ qoşulmayıb (serverdə API açarı təyin edilməyib)");
        }
        throttle.acquire(c.getId());
        var list = fromFirstUser(req.getMessages());
        var last = list.get(list.size() - 1);
        // Təsdiq yalnız müştərinin bu sorğudakı son mesajına görə yoxlanılır; tarixçədəki köməkçi mesajlarına etibar edilmir
        String image = "user".equals(last.getRole()) ? az.freight.service.assistant.AssistantImage.validate(req.getImage()) : null;
        // Açıq-aydın kənar mövzu (riyaziyyat, kod, uzun yad mətn): modeli çağırmadan imtina
        if ("user".equals(last.getRole()) && az.freight.service.assistant.TopicGuard.offTopic(last.getContent())) {
            return response(c, az.freight.service.assistant.TopicGuard.REFUSAL, null);
        }
        TurnContext ctx = new TurnContext(c, "user".equals(last.getRole()) ? last.getContent() : null, UUID.randomUUID().toString());
        // Şəkil yalnız son (cari) müştəri mesajına qoşulur; köhnə mesajların şəkli yenidən göndərilmir
        List<ChatMessage> history = new java.util.ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            var m = list.get(i);
            history.add(new ChatMessage(m.getRole(), m.getContent(), i == list.size() - 1 ? image : null));
        }
        LlmClient.Conversation conv = llm.start(AssistantPrompt.system(c, ZonedDateTime.now(clock).withZoneSameInstant(BAKU)),
                toolSchemas, history);

        long deadline = clock.millis() + totalTimeout.toMillis();
        OrderDto changed = null;
        String changeText = null;
        az.freight.dto.SupportOfferDto support = null;
        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            if (clock.millis() > deadline) {
                log.warn("Köməkçi ümumi vaxt limitini keçdi ({}), müştəri {}", totalTimeout, c.getId());
                return finish(c, changeText, changed, true);
            }
            LlmTurn turn;
            try {
                turn = conv.next();
            } catch (ApiException e) {
                // sifariş artıq yaradılıb/ləğv edilibsə, müştəri nəticəni görməlidir
                if (changed != null) return finish(c, changeText, changed, false);
                throw e;
            }
            if (!turn.wantsTools()) {
                AssistantResponse res = response(c, turn.text().isEmpty() ? "…" : turn.text(), changed);
                res.setSupport(support);
                return res;
            }
            List<ToolOutput> outputs = new ArrayList<>();
            for (ToolCall call : turn.toolCalls()) {
                ToolResult r = runSafely(ctx, call);
                if (r.support() != null) support = r.support();
                if (r.changed() != null) {
                    changed = r.changed();
                    changeText = r.text();
                }
                outputs.add(new ToolOutput(call.id(), r.text(), r.error()));
            }
            conv.addToolResults(turn, outputs);
        }
        return finish(c, changeText, changed, false);
    }

    /** Dil modeli qoşuludurmu (API açarı var). */
    public boolean configured() {
        return configured;
    }

    /**
     * Alətsiz bir sorğu (məs. canlı dəstək yazışmasından razılaşdırılmış qiyməti çıxarmaq). Qoşulmayıbsa null.
     * Modelin xətası {@link ApiException} kimi atılır.
     */
    public String complete(String system, String userText) {
        if (!configured) return null;
        LlmTurn turn = llm.start(system, json.createArrayNode(), List.of(new ChatMessage("user", userText))).next();
        return turn.text();
    }

    /** "Təsdiq et" düyməsi. */
    public AssistantResponse confirm(Customer c, String actionId) {
        throttle.acquire(c.getId());
        ToolResult r = tools.confirm(c, actionId);
        if (r.error()) throw new ApiException(HttpStatus.CONFLICT, r.text());
        return response(c, r.text(), r.changed());
    }

    /** "İmtina" düyməsi: layihə silinir, heç nə yaradılmır. */
    public AssistantResponse dismiss(Customer c, String actionId) {
        tools.dismiss(c, actionId);
        return response(c, "Layihə ləğv edildi, heç bir dəyişiklik edilmədi.", null);
    }

    public PendingActionDto pending(Customer c) {
        return PendingActionDto.of(tools.current(c));
    }

    private ToolResult runSafely(TurnContext ctx, ToolCall call) {
        try {
            return tools.run(ctx, call.name(), call.input());
        } catch (ApiException e) {
            return ToolResult.error("XƏTA: " + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Köməkçi aləti uğursuz oldu: {}", call.name(), e);
            return ToolResult.error("XƏTA: əməliyyat alınmadı");
        }
    }

    private AssistantResponse finish(Customer c, String changeText, OrderDto changed, boolean timedOut) {
        if (changed != null) return response(c, changeText, changed);
        if (timedOut) throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "Köməkçi vaxtında cavab vermədi, bir az sonra yenidən cəhd edin");
        return response(c, INCOMPLETE, null);
    }

    private AssistantResponse response(Customer c, String text, OrderDto changed) {
        return new AssistantResponse(text, changed, changed != null, PendingActionDto.of(tools.current(c)));
    }

    /**
     * Uzun söhbətdə tətbiq yalnız son mesajları göndərir və kəsik köməkçinin cavabı ilə başlaya bilər:
     * əvvəldəki köməkçi mesajları atılır (API söhbətin istifadəçi ilə başlamasını tələb edir).
     */
    public static <M extends AssistantRequest.Msg> List<M> fromFirstUser(List<M> list) {
        int i = 0;
        while (i < list.size() && !"user".equals(list.get(i).getRole())) i++;
        if (i == list.size()) throw new ApiException(HttpStatus.BAD_REQUEST, "Mesaj boşdur");
        return list.subList(i, list.size());
    }
}
