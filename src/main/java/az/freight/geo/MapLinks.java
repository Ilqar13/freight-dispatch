package az.freight.geo;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Google Maps linkindən nöqtə: uzun linkdə koordinat birbaşa oxunur (internetsiz), qısa linkdə
 * ({@code maps.app.goo.gl/…}) yalnız yönləndirmə ünvanı (Location başlığı) oxunur — səhifənin özü yüklənmir.
 * Server yalnız Google domenlərinə, yalnız https ilə, ən çox 3 addım gedir: başqa ünvana sorğu göndərmək olmaz (SSRF).
 * Bəzi linklərdə (məs. mağaza paylaşanda) koordinat olmur, yalnız ad/ünvan olur: onda {@link Resolved#query()} qaytarılır.
 */
@Component
public class MapLinks {

    private static final Logger log = LoggerFactory.getLogger(MapLinks.class);

    /** Sorğu göndərilə bilən hostlar (dəqiq uyğunluq). */
    static final Set<String> HOSTS = Set.of("maps.app.goo.gl", "goo.gl", "google.com", "www.google.com", "maps.google.com",
            "google.az", "www.google.az", "maps.google.az");

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final String NUM = "(-?\\d{1,3}\\.\\d+)";
    /** Yazılı koordinatda ən azı 3 rəqəm vergüldən sonra: "1.5, 2.5" kimi adi rəqəmlər koordinat sayılmasın. */
    private static final String NUM_STRICT = "(-?\\d{1,3}\\.\\d{3,})";
    /** Yer kartının öz nöqtəsi (ən dəqiq): ...!3d40.39!4d49.86 */
    private static final Pattern PLACE = Pattern.compile("!3d" + NUM + "!4d" + NUM);
    /** ?q=40.39,49.86 və oxşarları (sancaq paylaşanda belə olur). */
    private static final Pattern PARAM = Pattern.compile("[?&](?:q|query|ll|sll|center|destination|daddr)=" + NUM + ",\\s*\\+?" + NUM);
    /** /maps/search/40.39,+49.86 və ya /maps/place/40.39,49.86 */
    private static final Pattern PATH = Pattern.compile("/maps/(?:search|place|dir)/" + NUM + ",\\s*\\+?" + NUM);
    /** Xəritənin mərkəzi: /@40.39,49.86,17z (yer kartı yoxdursa). */
    private static final Pattern VIEW = Pattern.compile("/@" + NUM + "," + NUM);
    /** Sadəcə koordinat yazılıb: "40.3953, 49.8822" */
    private static final Pattern PLAIN = Pattern.compile("^\\s*" + NUM_STRICT + "\\s*[,;]\\s*" + NUM_STRICT + "\\s*$");
    private static final Pattern QUERY = Pattern.compile("[?&](?:q|query)=([^&#]+)");

    /** Qısa linkin yönləndirməsi (Location başlığı); yoxdursa boş. */
    @FunctionalInterface
    public interface Fetcher {
        Optional<String> location(URI uri) throws Exception;
    }

    /** Google xəritə səhifəsinin mətni (ilk ~2 MB); alınmasa boş. */
    @FunctionalInterface
    public interface PageReader {
        Optional<String> read(URI uri) throws Exception;
    }

    public record Point(double lat, double lon) { }

    /**
     * @param point  dəqiq nöqtə (varsa)
     * @param query  koordinat yoxdursa linkdəki yer adı/ünvan (ünvan axtarışı ilə tapılmalıdır)
     */
    public record Resolved(Point point, String query) { }

    private final boolean network;
    private final Fetcher fetcher;
    private final PageReader reader;
    private final Map<String, Optional<Resolved>> cache = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Optional<Resolved>> e) {
            return size() > 2000;
        }
    });

    @Autowired
    public MapLinks(@Value("${geo.map-links.network:true}") boolean network) {
        this(network, httpFetcher(), httpReader());
    }

    public MapLinks(boolean network, Fetcher fetcher) {
        this(network, fetcher, u -> Optional.empty());
    }

    public MapLinks(boolean network, Fetcher fetcher, PageReader reader) {
        this.network = network;
        this.fetcher = fetcher;
        this.reader = reader;
    }

    /** İnternetsiz: yalnız koordinatı olan uzun linklər və yazılı koordinatlar. */
    public static MapLinks offline() {
        return new MapLinks(false, u -> Optional.empty());
    }

    /** Mətndə xəritə linki və ya koordinat varmı (ünvan axtarışına göndərmədən əvvəl). */
    public static boolean looksLikeLink(String text) {
        if (text == null) return false;
        if (PLAIN.matcher(text).matches()) return true;
        Matcher m = URL.matcher(text);
        while (m.find()) {
            if (allowedHost(host(m.group()))) return true;
        }
        return false;
    }

    public Optional<Resolved> resolve(String text) {
        if (text == null || text.isBlank()) return Optional.empty();
        Matcher plain = PLAIN.matcher(text);
        if (plain.matches()) return point(plain.group(1), plain.group(2)).map(p -> new Resolved(p, null));
        Matcher m = URL.matcher(text);
        while (m.find()) {
            String url = m.group();
            if (!allowedHost(host(url))) continue;
            Optional<Resolved> hit = cache.get(url);
            if (hit != null) return hit;
            Optional<Resolved> r = follow(url);   // şəbəkə: kilidsiz
            cache.put(url, r);
            return r;
        }
        return Optional.empty();
    }

    private Optional<Resolved> follow(String start) {
        String url = start;
        String query = null;
        for (int hop = 0; hop < 4; hop++) {
            Optional<Point> p = coordinates(url);
            if (p.isPresent()) return Optional.of(new Resolved(p.get(), null));
            if (query == null) query = query(url);
            if (hop == 3 || !network || !shortOrRedirecting(url)) break;
            try {
                URI uri = URI.create(url);
                if (!safe(uri)) break;
                Optional<String> next = fetcher.location(uri);
                if (next.isEmpty()) break;
                String n = uri.resolve(next.get()).toString();
                if (n.equals(url)) break;
                if (!allowedHost(host(n))) {
                    log.warn("Xəritə linki Google-dan kənara yönləndirir, dayandırıldı: {}", host(n));
                    break;
                }
                log.info("Xəritə linki: {} → {}", cut(url), cut(n));
                url = n;
            } catch (Exception e) {
                log.info("Xəritə linki açılmadı ({}): {}", cut(url), e.toString());
                break;
            }
        }
        // Linkdə koordinat yoxdur (yer adı / ftid): Google səhifəsinin özündə nöqtə olur (xəritə önizləməsi və s.)
        if (network) {
            try {
                URI uri = URI.create(url);
                if (safe(uri)) {
                    Optional<String> page = reader.read(uri);
                    Optional<Point> p = page.flatMap(MapLinks::fromPage);
                    if (p.isPresent()) {
                        log.info("Xəritə linki: nöqtə səhifədən götürüldü ({})", cut(url));
                        return Optional.of(new Resolved(p.get(), null));
                    }
                    log.info("Xəritə linki: səhifədə nöqtə tapılmadı ({}, {} simvol)", cut(url), page.map(String::length).orElse(0));
                }
            } catch (Exception e) {
                log.info("Xəritə səhifəsi oxunmadı ({}): {}", cut(url), e.toString());
            }
        }
        if (query == null) query = placeName(url);
        return query == null ? Optional.empty() : Optional.of(new Resolved(null, query));
    }

    private static boolean safe(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getPort() == -1 && allowedHost(uri.getHost());
    }

    private static final Pattern STATIC_MAP = Pattern.compile("center=(-?\\d{1,3}\\.\\d+)(?:%2C|,)(-?\\d{1,3}\\.\\d+)");
    private static final Pattern APP_STATE = Pattern.compile("APP_INITIALIZATION_STATE=\\[\\[\\[[\\d.]+,(-?\\d{1,3}\\.\\d+),(-?\\d{1,3}\\.\\d+)\\]");
    private static final Pattern MAPS_URL = Pattern.compile("https?:(?:\\\\?/){2}(?:www\\.|maps\\.)?google\\.[a-z.]{2,6}(?:\\\\?/)maps[^\"'\\s<>]*");
    private static final Pattern PLACE_NAME = Pattern.compile("/maps/place/([^/@?]+)");

    /** Səhifədən nöqtə: əvvəl səhifədəki xəritə linkləri, sonra önizləmə şəklinin mərkəzi, sonra ilkin xəritə mərkəzi. */
    static Optional<Point> fromPage(String html) {
        if (html == null || html.isEmpty()) return Optional.empty();
        Matcher u = MAPS_URL.matcher(html);
        int n = 0;
        while (u.find() && n++ < 50) {
            Optional<Point> p = coordinates(u.group().replace("\\/", "/").replace("\\u0026", "&"));
            if (p.isPresent()) return p;
        }
        for (Pattern pt : new Pattern[] {STATIC_MAP}) {
            Matcher m = pt.matcher(html);
            if (m.find()) {
                Optional<Point> p = point(m.group(1), m.group(2));
                if (p.isPresent()) return p;
            }
        }
        Matcher a = APP_STATE.matcher(html);   // [zoom, lon, lat]
        if (a.find()) return point(a.group(2), a.group(1));
        return Optional.empty();
    }

    /** /maps/place/Ad+Soyad/ → "Ad Soyad" (ünvan axtarışı üçün). */
    static String placeName(String url) {
        Matcher m = PLACE_NAME.matcher(url);
        if (!m.find()) return null;
        String q = decode(m.group(1)).replace('+', ' ').trim();
        return q.isEmpty() || q.length() > 200 ? null : q;
    }

    private static String cut(String s) {
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }

    /** Linkdən koordinat (internetsiz). Yer kartının nöqtəsi xəritə mərkəzindən üstündür. */
    static Optional<Point> coordinates(String url) {
        String u = decode(url);
        for (Pattern p : new Pattern[] {PLACE, PARAM, PATH, VIEW}) {
            Matcher m = p.matcher(u);
            if (m.find()) {
                Optional<Point> pt = point(m.group(1), m.group(2));
                if (pt.isPresent()) return pt;
            }
        }
        return Optional.empty();
    }

    static String query(String url) {
        Matcher m = QUERY.matcher(url);
        if (!m.find()) return null;
        String q = decode(m.group(1)).replace('+', ' ').trim();
        return q.isEmpty() || q.length() > 200 ? null : q;
    }

    private static boolean shortOrRedirecting(String url) {
        String h = host(url);
        return "maps.app.goo.gl".equals(h) || "goo.gl".equals(h) || h.startsWith("maps.google.");
    }

    static boolean allowedHost(String host) {
        return host != null && HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }

    private static String host(String url) {
        try {
            String h = URI.create(url.trim()).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static Optional<Point> point(String lat, String lon) {
        try {
            double a = Double.parseDouble(lat);
            double o = Double.parseDouble(lon);
            if (a < -90 || a > 90 || o < -180 || o > 180 || (a == 0 && o == 0)) return Optional.empty();
            return Optional.of(new Point(a, o));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8).replace("%2B", "+");
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    private static final String BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0 Safari/537.36";

    /** Yalnız ilk 2 MB oxunur; yönləndirmələr izlənmir (yuxarıda ayrıca yoxlanır). */
    private static PageReader httpReader() {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
        return uri -> {
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6))
                    .header("User-Agent", BROWSER).header("Accept-Language", "az,en;q=0.8").GET().build();
            HttpResponse<java.io.InputStream> r = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream in = r.body()) {
                if (r.statusCode() != 200) return Optional.empty();
                return Optional.of(new String(in.readNBytes(2_000_000), StandardCharsets.UTF_8));
            }
        };
    }

    private static Fetcher httpFetcher() {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
        return uri -> {
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4))
                    .header("User-Agent", BROWSER).GET().build();
            HttpResponse<Void> r = http.send(req, HttpResponse.BodyHandlers.discarding());
            return r.statusCode() / 100 == 3 ? r.headers().firstValue("Location") : Optional.empty();
        };
    }
}
