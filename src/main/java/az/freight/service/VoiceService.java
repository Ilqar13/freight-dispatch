package az.freight.service;

import az.freight.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Mətn → səs (Microsoft Azure Speech, Azərbaycan dili: az-AZ-BanuNeural / az-AZ-BabekNeural).
 * Açar yalnız serverdə saxlanılır; brauzer hazır mp3 alır. Açar boşdursa söndürülüb.
 */
@Service
public class VoiceService {

    private static final Logger log = LoggerFactory.getLogger(VoiceService.class);
    static final int MAX_CHARS = 1500;
    private static final int MAX_PER_MINUTE = 20;
    private static final int CACHE_SIZE = 200;

    private final RestClient http;
    private final String key;
    private final String voice;
    private final String rate;
    private final boolean enabled;
    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    /** Eyni cümlə (məs. salamlama) təkrar pul xərcləməsin: son 200 nəticə yaddaşda */
    private final Map<String, byte[]> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) {
            return size() > CACHE_SIZE;
        }
    };

    public VoiceService(@Value("${tts.azure.key:}") String key,
                        @Value("${tts.azure.region:}") String region,
                        @Value("${tts.azure.voice:az-AZ-BanuNeural}") String voice,
                        @Value("${tts.azure.rate:+10%}") String rate) {
        this.key = key == null ? "" : key.trim();
        this.voice = voice == null || voice.isBlank() ? "az-AZ-BanuNeural" : voice.trim();
        this.rate = rate(rate);
        this.enabled = !this.key.isEmpty() && region != null && !region.isBlank();
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(5_000);
        f.setReadTimeout(30_000);
        String base = enabled ? "https://" + region.trim() + ".tts.speech.microsoft.com" : "http://localhost";
        this.http = RestClient.builder().baseUrl(base).requestFactory(f).build();
    }

    public boolean enabled() {
        return enabled;
    }

    public String voice() {
        return voice;
    }

    public String rate() {
        return rate;
    }

    /**
     * Oxuma sürəti: "+20%", "-10%", "1.2" (1.2 dəfə), və ya slow/medium/fast/x-fast.
     * Səhv dəyər verilibsə normal sürət ("0%") götürülür; həddən artıq sürət anlaşılmaz olduğu üçün +100%-lə məhdudlaşır.
     */
    static String rate(String raw) {
        String r = raw == null ? "" : raw.trim().toLowerCase();
        if (r.matches("(x-slow|slow|medium|fast|x-fast|default)")) return r;
        if (r.matches("[+-]?\\d{1,3}%")) {
            int v = Integer.parseInt(r.replace("%", "").replace("+", ""));
            v = Math.max(-50, Math.min(100, v));
            return (v >= 0 ? "+" : "") + v + "%";
        }
        if (r.matches("\\d(\\.\\d{1,2})?")) {
            double v = Math.max(0.5, Math.min(2.0, Double.parseDouble(r)));
            return String.valueOf(v);
        }
        return "0%";
    }

    /** @return mp3 (24 kHz, mono) */
    public byte[] speak(String who, String text) {
        if (!enabled) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səsləndirmə serverdə qoşulmayıb");
        String clean = clean(text);
        if (clean.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "Səsləndiriləcək mətn yoxdur");

        String id = hash(voice + "|" + rate + "|" + clean);
        synchronized (cache) {
            byte[] hit = cache.get(id);
            if (hit != null) return hit;
        }
        limit(who);

        String ssml = "<speak version='1.0' xml:lang='az-AZ'><voice name='" + voice + "'>"
                + "<prosody rate='" + rate + "'>" + escape(clean) + "</prosody></voice></speak>";
        try {
            byte[] mp3 = http.post().uri("/cognitiveservices/v1")
                    .header("Ocp-Apim-Subscription-Key", key)
                    .header("Content-Type", "application/ssml+xml")
                    .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
                    .header("User-Agent", "freight-dispatch")
                    .body(ssml.getBytes(StandardCharsets.UTF_8))
                    .retrieve()
                    .body(byte[].class);
            if (mp3 == null || mp3.length == 0) throw new ApiException(HttpStatus.BAD_GATEWAY, "Səs alınmadı");
            synchronized (cache) {
                cache.put(id, mp3);
            }
            return mp3;
        } catch (ApiException e) {
            throw e;
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            log.warn("Azure TTS xətası {}: {}", code, e.getResponseBodyAsString());
            if (code == 401 || code == 403) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səsləndirmə açarı və ya region səhvdir");
            if (code == 429) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Səsləndirmə limiti dolub, bir az sonra yenidən cəhd edin");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səsləndirmə hazırda işləmir");
        } catch (Exception e) {
            log.warn("Azure TTS-ə qoşulmaq olmadı: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Səsləndirmə hazırda işləmir");
        }
    }

    /**
     * Köməkçinin cavabı markdown-la gəlir: ulduzlar, başlıq və siyahı işarələri, emoji oxunmasın.
     * Çox uzun mətn kəsilir (pul və gözləmə).
     */
    static String clean(String text) {
        if (text == null) return "";
        String s = text
                .replace("₼", " manat")
                .replaceAll("\\*\\*|__|`|#+\\s*", "")
                .replaceAll("(?m)^\\s*[-*•]\\s+", "")
                .replaceAll("[\\p{So}\\p{Cn}\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}]", "")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("([^.!?:;,\\s])\\s*\\n\\s*", "$1. ")   // sətir sonu = cümlə sonu (fasilə)
                .replaceAll("\\s*\\n\\s*", " ")
                .trim();
        if (s.length() > MAX_CHARS) {
            int cut = s.lastIndexOf('.', MAX_CHARS);
            s = s.substring(0, cut > MAX_CHARS / 2 ? cut + 1 : MAX_CHARS);
        }
        return s;
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private void limit(String who) {
        long now = System.currentTimeMillis();
        Deque<Long> q = calls.computeIfAbsent(who, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > 60_000) q.pollFirst();
            if (q.size() >= MAX_PER_MINUTE) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çox tez-tez səsləndirmə, bir dəqiqə gözləyin");
            }
            q.addLast(now);
        }
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
