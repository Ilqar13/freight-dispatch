package az.freight.service;

import az.freight.exception.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

/**
 * Səsi mətnə çevirmə: daxili "stt" servisinə (Whisper, Azərbaycan dili) ötürür.
 * stt.url boşdursa söndürülüb: frontend brauzerin öz səs tanımasına qayıdır.
 */
@Service
public class SpeechService {

    private static final Logger log = LoggerFactory.getLogger(SpeechService.class);
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int MAX_PER_MINUTE = 10;

    private final RestClient http;
    private final String key;
    private final boolean enabled;
    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();

    public SpeechService(@Value("${stt.url:}") String url, @Value("${stt.key:}") String key) {
        this.enabled = url != null && !url.isBlank();
        this.key = key == null ? "" : key;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(3_000);
        f.setReadTimeout(90_000);   // CPU-da 30 saniyəlik səs ~10-20 saniyəyə tanınır
        this.http = RestClient.builder().baseUrl(enabled ? url : "http://localhost").requestFactory(f).build();
    }

    public boolean enabled() {
        return enabled;
    }

    /** @param who limit üçün açar, məs. "CUSTOMER:5" */
    public String transcribe(String who, MultipartFile audio) {
        if (!enabled) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səs tanıma serverdə qoşulmayıb");
        if (audio == null || audio.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "Səs faylı boşdur");
        if (audio.getSize() > MAX_BYTES) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Səs faylı çox böyükdür (maks. 5 MB)");
        limit(who);

        byte[] bytes;
        try {
            bytes = audio.getBytes();
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Səs faylı oxunmadı");
        }
        return send(bytes, audio.getOriginalFilename());
    }

    /** Artıq oxunmuş səs (məs. canlı dəstəkdə saxlanmış səs mesajı). Limit sayğacı işləyir. */
    public String transcribe(String who, byte[] bytes, String fileName) {
        if (!enabled) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səs tanıma serverdə qoşulmayıb");
        if (bytes == null || bytes.length == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Səs faylı boşdur");
        if (bytes.length > MAX_BYTES) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Səs faylı çox böyükdür (maks. 5 MB)");
        limit(who);
        return send(bytes, fileName);
    }

    private String send(byte[] bytes, String fileName) {
        String name = fileName == null || fileName.isBlank() ? "voice.webm" : fileName;
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("audio", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        try {
            JsonNode res = http.post().uri("/transcribe")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .header("X-Stt-Key", key)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            String text = res == null ? "" : res.path("text").asText("").trim();
            if (text.isEmpty()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Səs eşidilmədi, yenidən danışın");
            return text;
        } catch (ApiException e) {
            throw e;
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            log.warn("STT xətası {}: {}", code, e.getResponseBodyAsString());
            if (code == 413) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Səs çox uzundur, qısa danışın");
            if (code == 422 || code == 400) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Səs faylı oxunmadı");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səs tanıma hazırda işləmir");
        } catch (Exception e) {
            log.warn("STT servisinə qoşulmaq olmadı: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səs tanıma hazırda işləmir");
        }
    }

    private void limit(String who) {
        long now = System.currentTimeMillis();
        Deque<Long> q = calls.computeIfAbsent(who, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > 60_000) q.pollFirst();
            if (q.size() >= MAX_PER_MINUTE) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çox tez-tez səs göndərilir, bir dəqiqə gözləyin");
            }
            q.addLast(now);
        }
    }
}
