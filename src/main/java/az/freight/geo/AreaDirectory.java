package az.freight.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Şəhərdaxili ərazilər: rayon, qəsəbə, məhəllə, metro, böyük obyektlər ({@code classpath:geo/areas.json}).
 * Metro stansiyaları dəqiqdir, qalanları təxmini mərkəzdir. Koordinatı olmayan ərazi işləyəndə OpenStreetMap-dən
 * tapılır ({@link GeoService}). Siyahı internet olmadan da işləyir.
 */
@Component
public class AreaDirectory {

    /** @param lat null — koordinat siyahıda yoxdur (OSM-dən tapılmalıdır) */
    public record Area(String city, String name, String kind, Double lat, Double lon, List<String> aliases, boolean approx) {
        public boolean hasCoords() {
            return lat != null && lon != null;
        }
    }

    private final Map<String, List<Area>> byCity = new LinkedHashMap<>();

    public AreaDirectory(ObjectMapper json) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/geo/areas.json")) {
            if (in == null) return;
            JsonNode root = json.readTree(in).path("cities");
            root.fields().forEachRemaining(e -> {
                List<Area> list = new ArrayList<>();
                for (JsonNode a : e.getValue()) {
                    List<String> aliases = new ArrayList<>();
                    a.path("aliases").forEach(x -> aliases.add(x.asText()));
                    list.add(new Area(e.getKey(), a.path("name").asText(), a.path("kind").asText("QESEBE"),
                            a.hasNonNull("lat") ? a.get("lat").asDouble() : null,
                            a.hasNonNull("lon") ? a.get("lon").asDouble() : null,
                            List.copyOf(aliases), a.path("approx").asBoolean(true)));
                }
                byCity.put(e.getKey(), List.copyOf(list));
            });
        }
    }

    public List<String> cities() {
        return List.copyOf(byCity.keySet());
    }

    /** Şəhərin əraziləri (adı CityDirectory-dəki kimi; "Bakıda" kimi formalar da qəbul olunur). */
    public List<Area> areas(String city) {
        String key = cityKey(city);
        return key == null ? List.of() : byCity.getOrDefault(key, List.of());
    }

    /** Şəhər daxilində ərazini adla tapır: tam uyğunluq, sonra şəkilçisiz kök, sonra başlanğıc. */
    public Optional<Area> find(String city, String text) {
        if (text == null || text.isBlank()) return Optional.empty();
        return best(areas(city), text);
    }

    /** Bütün şəhərlər üzrə axtarış (avtotamamlama üçün). */
    public List<Area> search(String query, String city, int limit) {
        String q = Az.norm(query);
        if (q.length() < 2) return List.of();
        List<Area> pool = city == null || city.isBlank()
                ? byCity.values().stream().flatMap(List::stream).toList() : areas(city);
        List<Area> exact = new ArrayList<>();
        List<Area> prefix = new ArrayList<>();
        List<Area> contains = new ArrayList<>();
        for (Area a : pool) {
            int score = score(a, q);
            if (score == 3) exact.add(a);
            else if (score == 2) prefix.add(a);
            else if (score == 1) contains.add(a);
        }
        List<Area> out = new ArrayList<>(exact);
        out.addAll(prefix);
        out.addAll(contains);
        return out.size() > limit ? out.subList(0, limit) : out;
    }

    private static Optional<Area> best(List<Area> pool, String text) {
        String n = Az.norm(text);
        String st = Az.stem(text);
        for (Area a : pool) if (names(a).stream().anyMatch(x -> x.equals(n))) return Optional.of(a);
        for (Area a : pool) if (names(a).stream().anyMatch(x -> x.equals(st) || Az.stem(x).equals(st))) return Optional.of(a);
        if (st.length() >= 4) {
            for (Area a : pool) if (names(a).stream().anyMatch(x -> x.startsWith(st))) return Optional.of(a);
        }
        return Optional.empty();
    }

    private static int score(Area a, String q) {
        int best = 0;
        for (String x : names(a)) {
            if (x.equals(q)) return 3;
            if (x.startsWith(q)) best = Math.max(best, 2);
            else if (x.contains(q)) best = Math.max(best, 1);
        }
        return best;
    }

    private static List<String> names(Area a) {
        List<String> out = new ArrayList<>();
        out.add(Az.norm(a.name()));
        a.aliases().forEach(x -> out.add(Az.norm(x)));
        return out;
    }

    private String cityKey(String city) {
        if (city == null || city.isBlank()) return null;
        String n = Az.norm(city);
        String st = Az.stem(city);
        for (String k : byCity.keySet()) {
            String kn = Az.norm(k);
            if (kn.equals(n) || kn.equals(st) || Az.stem(k).equals(st)) return k;
        }
        return null;
    }
}
