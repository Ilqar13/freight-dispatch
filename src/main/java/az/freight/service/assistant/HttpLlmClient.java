package az.freight.service.assistant;

import az.freight.exception.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Hər iki provayder üçün ortaq HTTP hissəsi: vaxt limitləri və xətaların istifadəçi mesajına çevrilməsi. */
abstract class HttpLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(HttpLlmClient.class);

    protected final RestClient http;
    protected final ObjectMapper json;
    protected final String model;
    protected final int maxTokens;

    protected HttpLlmClient(RestClient http, ObjectMapper json, String model, int maxTokens) {
        this.http = http;
        this.json = json;
        this.model = model;
        this.maxTokens = maxTokens;
    }

    /**
     * Qoşulma və oxuma limiti olan klient. Model cavab vermirsə Tomcat axını sonsuz gözləmir:
     * oxuma limiti bir çağırışı, {@code AssistantService}-dəki ümumi limit isə bütün alət dövrünü məhdudlaşdırır.
     */
    static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(connectTimeout);
        f.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
    }

    protected JsonNode post(String uri, JsonNode body, Consumer<HttpHeaders> headers) {
        try {
            JsonNode res = http.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            if (res == null) throw new RestClientException("boş cavab");
            return res;
        } catch (ResourceAccessException e) {
            log.error("Köməkçi API vaxtında cavab vermədi: {}", e.getMessage());
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "Köməkçi vaxtında cavab vermədi, bir az sonra yenidən cəhd edin");
        } catch (RestClientException e) {
            log.error("Köməkçi API xətası: {}", e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Köməkçi hazırda cavab vermir, bir az sonra yenidən cəhd edin");
        }
    }
}
