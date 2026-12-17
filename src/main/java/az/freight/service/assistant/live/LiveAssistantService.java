package az.freight.service.assistant.live;

import az.freight.dto.PendingActionDto;
import az.freight.entity.Customer;
import az.freight.exception.ApiException;
import az.freight.scale.HitCounter;
import az.freight.service.assistant.AssistantPrompt;
import az.freight.service.assistant.AssistantTools;
import az.freight.service.assistant.ToolResult;
import az.freight.service.assistant.ToolSchemas;
import az.freight.service.assistant.TurnContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Canlı danışıq (Gemini Live): müştəri səslə danışır, model səslə cavab verir. Mövcud yazılı köməkçiyə əlavə
 * rejimdir — Whisper və Azure səsi olduğu kimi qalır.
 *
 * <pre>
 *  tətbiq ──POST /assistant/live/session──▶ backend ──auth_tokens──▶ Gemini   (açar serverdə qalır)
 *  tətbiq ◀── qısa ömürlü token (1 sessiya, model/təlimat/alətlər tokenə bağlı)
 *  tətbiq ══ WebSocket (səs) ══▶ Gemini
 *  Gemini ── toolCall ──▶ tətbiq ──POST /assistant/live/tool──▶ backend (AssistantTools, müştərinin öz hüquqları)
 * </pre>
 *
 * Təhlükəsizlik: alətlər yalnız serverdə, müştərinin tokeni ilə icra olunur; {@code confirm_action} canlı rejimdə
 * yoxdur — sifariş/ləğv yalnız ekrandakı "Təsdiq et" düyməsi ilə ({@code /assistant/actions/{id}/confirm}).
 * Model nə "eşitsə" də, müştərinin razılığı olmadan heç nə yaranmır.
 */
@Service
public class LiveAssistantService {

    private static final Logger log = LoggerFactory.getLogger(LiveAssistantService.class);
    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    static final String WS_HOST = "wss://generativelanguage.googleapis.com";

    static final String LIVE_RULES = """


            CANLI SƏSLİ DANIŞIQ REJİMİ (yuxarıdakı qaydalardan üstündür):
            - Müştəri ilə səslə danışırsan. Yalnız Azərbaycan dilində danış; müştəri rusca danışsa — rusca.
            - Cavabların qısa olsun: 1-3 cümlə. Siyahı, cədvəl, ulduz, emoji oxuma. Rəqəmləri sözlə de (18 ton — on səkkiz ton).
            - Bir dəfəyə ən çox bir-iki sual ver və müştərinin cavabını gözlə.
            - confirm_action aləti bu rejimdə YOXDUR. create_order və ya cancel_order layihə hazırlayandan sonra
              xülasəni qısa de (marşrut, yük, çəki, vaxt) və müştəriyə ekrandakı "Təsdiq et" düyməsini basmasını söylə.
              Müştəri "bəli" desə də sifarişi özün göndərə bilmirsən — düyməni xatırlat.
            - Müştəri susursa və ya səs aydın deyilsə, təxmin etmə: qısa soruş.
            """;

    private final AssistantTools tools;
    private final ObjectMapper json;
    private final HitCounter counter;
    private final Clock clock;
    private final RestClient http;

    private final boolean enabled;
    private final String apiKey;
    private final String model;
    private final String voice;
    private final String apiVersion;
    private final Duration sessionLength;
    private final int sessionsPerHour;

    /**
     * Mühit dəyişənləri boş ola bilər ({@code ASSISTANT_LIVE_ENABLED=} — .env-də dəyərsiz sətir): bu, tətbiqi
     * yıxmamalıdır. Ona görə dəyərlər mətn kimi alınır və boşdursa standart dəyər götürülür.
     */
    @Autowired
    public LiveAssistantService(AssistantTools tools, ObjectMapper json, HitCounter counter,
                                @Value("${assistant.live.enabled:false}") String enabled,
                                @Value("${assistant.live.api-key:}") String apiKey,
                                @Value("${assistant.live.model:}") String model,
                                @Value("${assistant.live.voice:}") String voice,
                                @Value("${assistant.live.api-url:}") String apiUrl,
                                @Value("${assistant.live.api-version:}") String apiVersion,
                                @Value("${assistant.live.session-length:}") String sessionLength,
                                @Value("${assistant.live.sessions-per-hour:}") String sessionsPerHour) {
        this(tools, json, counter, Clock.systemUTC(),
                restClient(or(apiUrl, "https://generativelanguage.googleapis.com")),
                Boolean.parseBoolean(or(enabled, "false")), apiKey, or(model, "gemini-3.8-live"), voice,
                or(apiVersion, "v1alpha"), duration(sessionLength, Duration.ofMinutes(15)),
                integer(sessionsPerHour, 10));
    }

    static String or(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    static Duration duration(String v, Duration fallback) {
        if (v == null || v.isBlank()) return fallback;
        try {
            return org.springframework.boot.convert.DurationStyle.detectAndParse(v.trim());
        } catch (IllegalArgumentException e) {
            log.warn("assistant.live.session-length yanlışdır ({}), {} götürülür", v, fallback);
            return fallback;
        }
    }

    static int integer(String v, int fallback) {
        if (v == null || v.isBlank()) return fallback;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            log.warn("assistant.live.sessions-per-hour yanlışdır ({}), {} götürülür", v, fallback);
            return fallback;
        }
    }

    LiveAssistantService(AssistantTools tools, ObjectMapper json, HitCounter counter, Clock clock, RestClient http,
                         boolean enabled, String apiKey, String model, String voice, String apiVersion,
                         Duration sessionLength, int sessionsPerHour) {
        this.tools = tools;
        this.json = json;
        this.counter = counter;
        this.clock = clock;
        this.http = http;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.enabled = enabled && !this.apiKey.isEmpty();
        this.model = model.startsWith("models/") ? model : "models/" + model;
        this.voice = voice == null ? "" : voice.trim();
        this.apiVersion = apiVersion;
        this.sessionLength = sessionLength;
        this.sessionsPerHour = sessionsPerHour;
    }

    private static RestClient restClient(String baseUrl) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
    }

    public boolean enabled() {
        return enabled;
    }

    // ------------------------------------------------------------------ sessiya

    public LiveSessionDto openSession(Customer c) {
        if (!enabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Canlı danışıq qoşulmayıb");
        }
        if (counter.hit("live:" + c.getId(), Duration.ofHours(1)) > sessionsPerHour) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Canlı danışıq limiti doldu, bir az sonra yenidən cəhd edin");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        ObjectNode body = tokenRequest(c, now);
        JsonNode res;
        try {
            res = http.post().uri("/{v}/auth_tokens", apiVersion)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            // Gemini-nin xəta mətni loga (açar orada olmur), müştəriyə ümumi mesaj
            log.error("Gemini token xətası {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw unavailable();
        } catch (RestClientException e) {
            log.error("Gemini-yə qoşulmaq olmadı: {}", e.getMessage());
            throw unavailable();
        }
        String token = res == null ? "" : res.path("name").asText("");
        if (!token.startsWith("auth_tokens/")) {
            log.error("Gemini gözlənilməz token cavabı qaytardı");
            throw unavailable();
        }
        String url = WS_HOST + "/ws/google.ai.generativelanguage." + apiVersion
                + ".GenerativeService.BidiGenerateContentConstrained?access_token=" + token;
        return new LiveSessionDto(token, model, apiVersion, url, now.plus(Duration.ofMinutes(1)), now.plus(sessionLength));
    }

    /**
     * {@code POST /v1alpha/auth_tokens} gövdəsi. {@code fieldMask} verilmir: {@code bidiGenerateContentSetup}-dakı
     * bütün sahələr kilidlənir — klient təlimatı, alətləri və ya modeli dəyişə bilmir.
     */
    ObjectNode tokenRequest(Customer c, Instant now) {
        ObjectNode body = json.createObjectNode();
        body.put("uses", 1);
        body.put("expireTime", now.plus(sessionLength).toString());
        body.put("newSessionExpireTime", now.plus(Duration.ofMinutes(1)).toString());

        ObjectNode setup = body.putObject("bidiGenerateContentSetup");
        setup.put("model", model);
        ObjectNode gen = setup.putObject("generationConfig");
        gen.putArray("responseModalities").add("AUDIO");
        if (!voice.isEmpty()) {
            gen.putObject("speechConfig").putObject("voiceConfig").putObject("prebuiltVoiceConfig").put("voiceName", voice);
        }
        String prompt = AssistantPrompt.system(c, ZonedDateTime.ofInstant(now, BAKU)) + LIVE_RULES;
        setup.putObject("systemInstruction").putArray("parts").addObject().put("text", prompt);
        setup.putArray("tools").addObject()
                .set("functionDeclarations", GeminiToolSchemas.functionDeclarations(json, ToolSchemas.build(json)));
        // Ekranda söhbətin mətni: müştərinin dediyi və modelin cavabı
        setup.putObject("inputAudioTranscription");
        setup.putObject("outputAudioTranscription");
        // Uzun danışıqda kontekst dolmasın
        setup.putObject("contextWindowCompression").putObject("slidingWindow");
        return body;
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "Canlı danışıq hazırda əlçatan deyil, yazılı köməkçidən istifadə edin");
    }

    // ------------------------------------------------------------------ alətlər

    /** Gemini-nin istədiyi aləti müştərinin adından icra edir (yazılı köməkçinin eyni alətləri). */
    public LiveToolResultDto runTool(Customer c, LiveToolRequest req) {
        if (!enabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Canlı danışıq qoşulmayıb");
        }
        // Bir danışıqda adətən bir neçə alət; limit sui-istifadəyə qarşıdır (sessiya başına deyil, dəqiqəyə)
        if (counter.hit("live-tool:" + c.getId(), Duration.ofMinutes(1)) > 30) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çox sorğu, bir az gözləyin");
        }
        String name = req.name();
        if (GeminiToolSchemas.EXCLUDED.contains(name)) {
            return result(c, ToolResult.error("Bu rejimdə təsdiq yalnız ekrandakı \"Təsdiq et\" düyməsi ilədir. Müştəriyə bunu de."));
        }
        JsonNode args = req.args() == null || req.args().isNull() ? json.createObjectNode() : req.args();
        // lastUserMessage=null: söhbətdən təsdiq mümkün deyil; hər çağırış öz requestId-si ilə
        TurnContext ctx = new TurnContext(c, null, UUID.randomUUID().toString());
        ToolResult r;
        try {
            r = tools.run(ctx, name, args);
        } catch (ApiException e) {
            r = ToolResult.error("XƏTA: " + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Canlı danışıq aləti uğursuz oldu: {}", name, e);
            r = ToolResult.error("XƏTA: əməliyyat alınmadı");
        }
        return result(c, r);
    }

    private LiveToolResultDto result(Customer c, ToolResult r) {
        return new LiveToolResultDto(r.text(), r.error(), r.changed(), PendingActionDto.of(tools.current(c)), r.support());
    }
}
