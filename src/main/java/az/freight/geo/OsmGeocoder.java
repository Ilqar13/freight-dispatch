package az.freight.geo;

import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Ünvan axtarışı OpenStreetMap Nominatim ilə (pulsuz, açarsız). İctimai serverin qaydaları: saniyədə ən çox 1 sorğu,
 * tanınan User-Agent, nəticələrin keşlənməsi — hamısı burada. Çox istifadə olunsa öz Nominatim serverinizi qurun
 * ({@code GEO_NOMINATIM_URL}). Xidmət əlçatan olmasa boş nəticə qaytarılır: forma və köməkçi işləməyə davam edir
 * (məhəllə siyahısı və şəhər mərkəzi ilə).
 */
@Component
public class OsmGeocoder {

    private static final Logger log = LoggerFactory.getLogger(OsmGeocoder.class);
    private static final long CACHE_TTL_MS = Duration.ofDays(7).toMillis();
    private static final long MISS_TTL_MS = Duration.ofMinutes(10).toMillis();
    private static final int CACHE_SIZE = 5000;

    private final boolean enabled;
    private final RestClient http;
    private final String userAgent;
    private long nextSlot = 0;

    private record Cached(Object value, long expires) { }

    private final Map<String, Cached> cache = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    public OsmGeocoder(@Value("${geo.nominatim.enabled:true}") boolean enabled,
                       @Value("${geo.nominatim.url:https://nominatim.openstreetmap.org}") String url,
                       @Value("${geo.nominatim.contact:}") String contact) {
        this.enabled = enabled;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(3));
        f.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().baseUrl(url.replaceAll("/+$", "")).requestFactory(f).build();
        this.userAgent = "FreightDispatch/1.0" + (contact == null || contact.isBlank() ? "" : " (" + contact.trim() + ")");
    }

    public boolean enabled() {
        return enabled;
    }

    /** Azərbaycan daxilində axtarış. */
    @SuppressWarnings("unchecked")
    public List<GeoPlace> search(String query, int limit) {
        if (!enabled || query == null || query.isBlank()) return List.of();
        String q = query.trim();
        String key = "s:" + Az.norm(q) + ":" + limit;
        Object hit = cached(key);
        if (hit != null) {
            count("search", "cache");
            return (List<GeoPlace>) hit;
        }
        JsonNode res = call("search", "/search?format=jsonv2&addressdetails=1&countrycodes=az&accept-language=az&limit=" + limit
                + "&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
        if (res == null) return List.of();
        List<GeoPlace> out = new ArrayList<>();
        for (JsonNode r : res) {
            GeoPlace p = toPlace(r);
            if (p != null) out.add(p);
        }
        count("search", out.isEmpty() ? "empty" : "ok");
        put(key, List.copyOf(out), out.isEmpty() ? MISS_TTL_MS : CACHE_TTL_MS);
        return out;
    }

    /** Koordinatdan ünvan (xəritədə nöqtə seçiləndə). */
    public Optional<GeoPlace> reverse(double lat, double lon) {
        if (!enabled) return Optional.empty();
        // ~10 m dəqiqliklə keş
        String key = String.format(java.util.Locale.ROOT, "r:%.4f,%.4f", lat, lon);
        Object hit = cached(key);
        if (hit != null) {
            count("reverse", "cache");
            return Optional.ofNullable(hit instanceof GeoPlace g ? g : null);
        }
        JsonNode r = call("reverse", String.format(java.util.Locale.ROOT,
                "/reverse?format=jsonv2&addressdetails=1&accept-language=az&zoom=18&lat=%.6f&lon=%.6f", lat, lon));
        GeoPlace p = r == null || r.has("error") ? null : toPlace(r);
        if (r != null) count("reverse", p == null ? "empty" : "ok");
        put(key, p == null ? "none" : p, p == null ? MISS_TTL_MS : CACHE_TTL_MS);
        return Optional.ofNullable(p);
    }

    private JsonNode call(String op, String path) {
        if (!waitForSlot()) {
            log.debug("Nominatim: növbə doludur, sorğu atlandı");
            count(op, "skipped");
            return null;
        }
        Timer.Sample t = Timer.start(Metrics.globalRegistry);
        try {
            JsonNode body = http.get().uri(path).header("User-Agent", userAgent).retrieve().body(JsonNode.class);
            t.stop(latency(op, "ok"));
            return body;
        } catch (RestClientException e) {
            t.stop(latency(op, "error"));
            count(op, "error");
            log.warn("Nominatim cavab vermədi: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Grafana: freight_geo_osm_requests_total{op=search|reverse, result=ok|empty|cache|skipped|error}.
     * "skipped" çoxalırsa saniyədə 1 sorğu limitinə çatılıb — öz Nominatim serveri lazımdır.
     */
    private static void count(String op, String result) {
        Metrics.counter("freight.geo.osm.requests", "op", op, "result", result).increment();
    }

    private static Timer latency(String op, String outcome) {
        return Timer.builder("freight.geo.osm.latency").tag("op", op).tag("outcome", outcome)
                .publishPercentileHistogram().description("Nominatim cavab müddəti").register(Metrics.globalRegistry);
    }

    /** İctimai server qaydası: saniyədə ən çox 1 sorğu. 3 saniyədən çox gözləmə lazımdırsa sorğu atlanır. */
    private boolean waitForSlot() {
        long wait;
        synchronized (this) {
            long now = System.currentTimeMillis();
            wait = Math.max(0, nextSlot - now);
            if (wait > 3000) return false;
            nextSlot = Math.max(now, nextSlot) + 1100;
        }
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    static GeoPlace toPlace(JsonNode r) {
        if (!r.hasNonNull("lat") || !r.hasNonNull("lon")) return null;
        double lat = r.path("lat").asDouble();
        double lon = r.path("lon").asDouble();
        JsonNode a = r.path("address");
        String city = first(a, "city", "town", "village", "municipality", "county", "state");
        String area = first(a, "suburb", "neighbourhood", "quarter", "city_district", "district", "hamlet");
        String road = first(a, "road", "pedestrian", "street");
        String house = a.path("house_number").asText("");
        String name = r.path("name").asText("");

        StringBuilder label = new StringBuilder();
        if (!name.isBlank() && (road == null || !name.equals(road))) label.append(name);
        if (road != null) {
            if (label.length() > 0) label.append(", ");
            label.append(road);
            if (!house.isBlank()) label.append(' ').append(house);
        }
        if (label.length() == 0 && area != null) label.append(area);
        if (label.length() == 0) label.append(r.path("display_name").asText(""));

        List<String> parts = new ArrayList<>();
        if (city != null) parts.add(city);
        if (area != null && !area.equals(city)) parts.add(area);
        String lbl = label.toString();
        if (!lbl.isBlank() && !lbl.equals(area) && !lbl.equals(city)) parts.add(lbl);
        GeoPlace.Precision precision = road != null || !name.isBlank() ? GeoPlace.Precision.ADDRESS
                : area != null ? GeoPlace.Precision.AREA : GeoPlace.Precision.CITY;
        return new GeoPlace(lbl, String.join(", ", parts), lat, lon, city, area, precision, "OSM");
    }

    private static String first(JsonNode a, String... keys) {
        for (String k : keys) {
            String v = a.path(k).asText("");
            if (!v.isBlank()) return v;
        }
        return null;
    }

    private synchronized Object cached(String key) {
        Cached c = cache.get(key);
        if (c == null) return null;
        if (c.expires() < System.currentTimeMillis()) {
            cache.remove(key);
            return null;
        }
        return c.value();
    }

    private synchronized void put(String key, Object value, long ttl) {
        cache.put(key, new Cached(value, System.currentTimeMillis() + ttl));
    }
}
