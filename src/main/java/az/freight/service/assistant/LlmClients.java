package az.freight.service.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.web.client.RestClient;

/** Konfiqurasiyaya görə provayder seçimi. */
public final class LlmClients {

    public static final int MAX_TOKENS = 1024;

    private LlmClients() {
    }

    public static boolean openAiStyle(String provider) {
        return !"anthropic".equalsIgnoreCase(provider);
    }

    public static String defaultModel(String provider) {
        return openAiStyle(provider) ? "deepseek-flash" : "claude-sonnet-5-5";   // deepseek-flash: mətn + şəkil
    }

    public static String defaultUrl(String provider) {
        return openAiStyle(provider) ? "https://api.deepseek.com" : "https://api.anthropic.com";
    }

    /** Vaxt limitli HTTP klienti ilə. */
    public static LlmClient create(String provider, String apiKey, String model, String apiUrl, ObjectMapper json,
                                   Duration connectTimeout, Duration readTimeout) {
        String url = apiUrl == null || apiUrl.isBlank() ? defaultUrl(provider) : apiUrl;
        return create(provider, apiKey, model, json, HttpLlmClient.restClient(url, connectTimeout, readTimeout));
    }

    /** Hazır klientlə (testlərdə MockRestServiceServer-ə bağlı). */
    public static LlmClient create(String provider, String apiKey, String model, ObjectMapper json, RestClient http) {
        String m = model == null || model.isBlank() ? defaultModel(provider) : model;
        return openAiStyle(provider)
                ? new OpenAiClient(http, json, apiKey, m, MAX_TOKENS)
                : new AnthropicClient(http, json, apiKey, m, MAX_TOKENS);
    }
}
