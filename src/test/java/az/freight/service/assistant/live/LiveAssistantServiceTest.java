package az.freight.service.assistant.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import az.freight.exception.ApiException;
import az.freight.scale.MemoryHitCounter;
import az.freight.service.assistant.AssistantTools;
import az.freight.service.assistant.ToolResult;
import az.freight.service.assistant.ToolSchemas;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class LiveAssistantServiceTest {

    private final ObjectMapper json = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-14T08:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final AssistantTools tools = mock(AssistantTools.class);

    private LiveAssistantService service(boolean enabled, String key, String voice) {
        return new LiveAssistantService(tools, json, new MemoryHitCounter(clock), clock, RestClient.create("http://localhost:1"),
                enabled, key, "gemini-test-live", voice, "v1alpha", Duration.ofMinutes(15), 2);
    }

    private Customer customer() {
        Customer c = new Customer();
        c.setId(7L);
        c.setName("Test MMC");
        c.setPhone("+994500000000");
        c.setStatus(CustomerStatus.ACTIVE);
        return c;
    }

    @Test
    void tokenIsSingleUseShortLivedAndLocksModelPromptAndTools() {
        ObjectNode body = service(true, "k", "Kore").tokenRequest(customer(), now);

        assertThat(body.path("uses").asInt()).isEqualTo(1);
        assertThat(body.path("expireTime").asText()).isEqualTo("2026-12-14T08:15:00Z");
        assertThat(body.path("newSessionExpireTime").asText()).isEqualTo("2026-12-14T08:01:00Z");
        assertThat(body.has("fieldMask")).as("fieldMask yoxdur → bütün setup kilidlənir").isFalse();

        JsonNode setup = body.path("bidiGenerateContentSetup");
        assertThat(setup.path("model").asText()).isEqualTo("models/gemini-test-live");
        assertThat(setup.path("generationConfig").path("responseModalities").get(0).asText()).isEqualTo("AUDIO");
        assertThat(setup.at("/generationConfig/speechConfig/voiceConfig/prebuiltVoiceConfig/voiceName").asText()).isEqualTo("Kore");
        String prompt = setup.at("/systemInstruction/parts/0/text").asText();
        assertThat(prompt).contains("Test MMC").contains("CANLI SƏSLİ DANIŞIQ").contains("Təsdiq et");
        assertThat(setup.has("inputAudioTranscription")).isTrue();
        assertThat(setup.has("outputAudioTranscription")).isTrue();
    }

    @Test
    void toolsAreConvertedAndConfirmActionIsNotOffered() {
        JsonNode decls = service(true, "k", "").tokenRequest(customer(), now)
                .at("/bidiGenerateContentSetup/tools/0/functionDeclarations");
        List<String> names = new ArrayList<>();
        decls.forEach(d -> names.add(d.path("name").asText()));

        assertThat(names).contains("create_order", "check_fleet", "list_my_orders", "cancel_order", "service_catalog")
                .doesNotContain("confirm_action");
        JsonNode create = decls.findParents("name").stream()
                .filter(n -> "create_order".equals(n.path("name").asText())).findFirst().orElseThrow();
        assertThat(create.at("/parameters/type").asText()).isEqualTo("OBJECT");
        assertThat(create.at("/parameters/properties/tons/type").asText()).isEqualTo("NUMBER");
        assertThat(create.at("/parameters/properties/parts/items/type").asText()).isEqualTo("OBJECT");
        assertThat(create.at("/parameters/required").toString()).contains("pickup_city");
    }

    @Test
    void noVoiceMeansNoSpeechConfig() {
        JsonNode setup = service(true, "k", "").tokenRequest(customer(), now).path("bidiGenerateContentSetup");
        assertThat(setup.path("generationConfig").has("speechConfig")).isFalse();
    }

    @Test
    void everyToolSchemaTypeIsGeminiType() {
        JsonNode decls = GeminiToolSchemas.functionDeclarations(json, ToolSchemas.build(json));
        List<String> types = decls.findValuesAsText("type");
        assertThat(types).isNotEmpty().allMatch(t -> List.of("OBJECT", "STRING", "NUMBER", "INTEGER", "BOOLEAN", "ARRAY").contains(t));
    }

    @Test
    void disabledWithoutKey() {
        LiveAssistantService s = service(true, " ", "");
        assertThat(s.enabled()).isFalse();
        assertThatThrownBy(() -> s.openSession(customer())).isInstanceOf(ApiException.class);
    }

    @Test
    void sessionsAreRateLimitedPerCustomer() {
        LiveAssistantService s = service(true, "k", "");
        // 1-ci və 2-ci cəhd Gemini-yə gedir (burada əlçatan deyil → 502), 3-cü limitə düşür (429)
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> s.openSession(customer())).isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(502));
        }
        assertThatThrownBy(() -> s.openSession(customer())).isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(429));
    }

    @Test
    void confirmActionIsRefusedWithoutTouchingTools() {
        LiveToolResultDto r = service(true, "k", "").runTool(customer(), new LiveToolRequest("confirm_action", null));
        assertThat(r.error()).isTrue();
        assertThat(r.result()).contains("Təsdiq et");
        verify(tools, never()).run(any(), eq("confirm_action"), any());
    }

    @Test
    void toolRunsWithoutChatConfirmationContext() {
        when(tools.run(any(), eq("list_my_orders"), any())).thenAnswer(inv -> {
            var ctx = (az.freight.service.assistant.TurnContext) inv.getArgument(0);
            assertThat(ctx.lastUserMessage()).as("canlı rejimdə söhbətdən təsdiq yoxdur").isNull();
            assertThat(ctx.customer().getId()).isEqualTo(7L);
            return ToolResult.info("Sifariş yoxdur");
        });
        LiveToolResultDto r = service(true, "k", "").runTool(customer(), new LiveToolRequest("list_my_orders", json.createObjectNode()));
        assertThat(r.error()).isFalse();
        assertThat(r.result()).isEqualTo("Sifariş yoxdur");
    }

    @Test
    void blankEnvironmentValuesFallBackToDefaults() {
        assertThat(LiveAssistantService.or("", "false")).isEqualTo("false");
        assertThat(LiveAssistantService.or("  true ", "false")).isEqualTo("true");
        assertThat(LiveAssistantService.duration("", Duration.ofMinutes(15))).isEqualTo(Duration.ofMinutes(15));
        assertThat(LiveAssistantService.duration("10m", Duration.ofMinutes(15))).isEqualTo(Duration.ofMinutes(10));
        assertThat(LiveAssistantService.duration("bad", Duration.ofMinutes(15))).isEqualTo(Duration.ofMinutes(15));
        assertThat(LiveAssistantService.integer("", 10)).isEqualTo(10);
        assertThat(LiveAssistantService.integer("x", 10)).isEqualTo(10);
        // Boş ASSISTANT_LIVE_ENABLED tətbiqi yıxmır: sadəcə söndürülmüş sayılır
        LiveAssistantService s = new LiveAssistantService(tools, json, new MemoryHitCounter(clock),
                "", "", "", "", "", "", "", "");
        assertThat(s.enabled()).isFalse();
    }
}
