package az.freight.payment;

import az.freight.exception.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Epoint.az (Azərbaycan). Sorğu: {@code data} = base64(JSON), {@code signature} = base64(sha1(private + data + private)).
 * Nəticə {@code result_url}-ə eyni formatda gəlir (Epoint kabinetində təyin olunur: .../api/payments/epoint/result).
 * Sahə adlarını canlıya çıxmazdan əvvəl Epoint-in test (sandbox) rejimində yoxlayın.
 */
public class EpointGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(EpointGateway.class);

    private final PaymentsProperties.Epoint cfg;
    private final PaymentsProperties props;
    private final ObjectMapper json;
    private final RestClient http;

    public EpointGateway(PaymentsProperties props, ObjectMapper json, RestClient.Builder builder) {
        this.props = props;
        this.cfg = props.epoint();
        this.json = json;
        this.http = builder.baseUrl(cfg.url()).build();
    }

    @Override
    public String name() {
        return "EPOINT";
    }

    @Override
    public Checkout start(Payment p, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("public_key", cfg.publicKey());
        body.put("amount", String.format(Locale.ROOT, "%.2f", p.getAmount()));
        body.put("currency", p.getCurrency());
        body.put("language", "az");
        body.put("order_id", p.getReference());
        body.put("description", description);
        body.put("success_redirect_url", props.successUrl());
        body.put("error_redirect_url", props.errorUrl());
        String data;
        try {
            data = Base64.getEncoder().encodeToString(json.writeValueAsBytes(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("data", data);
        form.add("signature", sign(cfg.privateKey(), data));
        try {
            JsonNode r = http.post().uri("/api/1/request").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(JsonNode.class);
            if (r != null && "success".equalsIgnoreCase(r.path("status").asText()) && r.hasNonNull("redirect_url")) {
                return new Checkout(r.get("redirect_url").asText(), r.path("transaction").asText(null));
            }
            log.warn("Epoint ödəniş səhifəsi yaratmadı: {}", r);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Ödəniş xidməti hazırda cavab vermir. Bir azdan yenidən cəhd edin");
        } catch (RestClientException e) {
            log.warn("Epoint əlçatan deyil: {}", e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Ödəniş xidməti hazırda cavab vermir. Bir azdan yenidən cəhd edin");
        }
    }

    /** Nəticə bildirişi: imza düz deyilsə boş (saxta sorğu). */
    public Optional<Result> parse(String data, String signature) {
        if (data == null || signature == null || !MessageDigest.isEqual(
                sign(cfg.privateKey(), data).getBytes(StandardCharsets.US_ASCII), signature.trim().getBytes(StandardCharsets.US_ASCII))) {
            return Optional.empty();
        }
        try {
            JsonNode n = json.readTree(Base64.getDecoder().decode(data));
            String status = n.path("status").asText("");
            Double amount = n.hasNonNull("amount") ? n.get("amount").asDouble() : null;
            String msg = n.path("message").asText(n.path("code").asText(null));
            return Optional.of(new Result(n.path("order_id").asText(null), "success".equalsIgnoreCase(status), amount,
                    n.path("transaction").asText(null), msg));
        } catch (Exception e) {
            log.warn("Epoint bildirişi oxunmadı: {}", e.getMessage());
            return Optional.empty();
        }
    }

    static String sign(String privateKey, String data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest((privateKey + data + privateKey).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
