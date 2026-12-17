package az.freight.geo;

import az.freight.geo.AreaDirectory.Area;
import az.freight.service.assistant.CityDirectory;
import az.freight.util.GeoUtils;
import io.micrometer.core.instrument.Metrics;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Yer tapmaq: öz məhəllə siyahımız (internet olmadan da işləyir) + OpenStreetMap (küçə, bina, hər şəhər).
 *
 * <p>Dəqiqlik pilləsi — ən yaxşısı seçilir:
 * <ol>
 *   <li><b>ADDRESS</b>: küçə/bina OSM-də tapıldı (məhəllə/şəhər daxilində);</li>
 *   <li><b>AREA</b>: məhəllə siyahımızda var (və ya OSM-də tapıldı) — onun mərkəzi;</li>
 *   <li><b>CITY</b>: yalnız şəhər — şəhər mərkəzi (dispetçer xəritədə dəqiqləşdirir).</li>
 * </ol>
 */
@Service
public class GeoService {

    /** Tapılan nöqtə şəhərdən bu qədər uzaqdırsa, başqa yerin eyni adlı küçəsidir — götürülmür. */
    static final double MAX_KM_FROM_CITY = 60;

    private final AreaDirectory areas;
    private final OsmGeocoder osm;

    private final MapLinks links;

    public GeoService(AreaDirectory areas, OsmGeocoder osm) {
        this(areas, osm, MapLinks.offline());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GeoService(AreaDirectory areas, OsmGeocoder osm, MapLinks links) {
        this.areas = areas;
        this.osm = osm;
        this.links = links;
    }

    /**
     * Google Maps linki və ya yazılı koordinat → dəqiq nöqtə (ünvanı geri tapılır). Linkdə koordinat yoxdursa
     * (yalnız yer adı) ad ünvan axtarışı ilə tapılır. Link deyilsə boş.
     */
    public Optional<GeoPlace> fromLink(String text) {
        if (!MapLinks.looksLikeLink(text)) return Optional.empty();
        Optional<MapLinks.Resolved> r = links.resolve(text);
        if (r.isEmpty()) return Optional.empty();
        if (r.get().point() != null) {
            MapLinks.Point pt = r.get().point();
            GeoPlace near = reverse(pt.lat(), pt.lon());
            return Optional.of(new GeoPlace("Xəritə linki: " + near.label(), near.address(), pt.lat(), pt.lon(),
                    near.city(), near.area(), GeoPlace.Precision.ADDRESS, "LINK"));
        }
        return byName(r.get().query())
                .map(p -> new GeoPlace(p.label(), p.address(), p.lat(), p.lon(), p.city(), p.area(), p.precision(), "LINK"));
    }

    /**
     * Linkdə yalnız ad var ("Sea Breeze Resort, Nardaran 1000"): əvvəl tam ad, sonra vergüllə ayrılan hissələr
     * sondan əvvələ (adətən qəsəbə/şəhər), rəqəmlər atılır. Tapılan məhəllədirsə dəqiqlik AREA olur — sürücü dəqiqləşdirir.
     */
    private Optional<GeoPlace> byName(String query) {
        if (query == null || query.isBlank()) return Optional.empty();
        List<String> tries = new ArrayList<>();
        tries.add(query.trim());
        String[] parts = query.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String t = parts[i].replaceAll("\\d+", " ").replaceAll("\\s+", " ").trim();
            if (t.length() >= 3 && !tries.contains(t)) tries.add(t);
        }
        for (String t : tries) {
            List<GeoPlace> found = search(t, null, 1);
            if (!found.isEmpty()) return Optional.of(found.get(0));
        }
        return Optional.empty();
    }

    /** Avtotamamlama: əvvəl məhəllə siyahısı, sonra OSM ünvanları. */
    public List<GeoPlace> search(String query, String city, int limit) {
        if (MapLinks.looksLikeLink(query)) return fromLink(query).map(List::of).orElse(List.of());
        List<GeoPlace> out = new ArrayList<>();
        for (Area a : areas.search(query, city, limit)) {
            areaPlace(a).ifPresent(out::add);
        }
        if (out.size() < limit && query != null && query.trim().length() >= 3) {
            String q = city == null || city.isBlank() || Az.norm(query).contains(Az.norm(city)) ? query : query + ", " + city;
            for (GeoPlace p : osm.search(q, limit)) {
                boolean dup = out.stream().anyMatch(x -> GeoUtils.haversineKm(x.lat(), x.lon(), p.lat(), p.lon()) < 0.15);
                if (!dup && out.size() < limit) out.add(p);
            }
        }
        return out;
    }

    /** Xəritədə seçilən nöqtənin ünvanı; OSM yoxdursa ən yaxın məhəllə. */
    public GeoPlace reverse(double lat, double lon) {
        Optional<GeoPlace> p = osm.reverse(lat, lon);
        if (p.isPresent()) return p.get();
        Area near = null;
        double best = Double.MAX_VALUE;
        for (String c : areas.cities()) {
            for (Area a : areas.areas(c)) {
                if (!a.hasCoords()) continue;
                double km = GeoUtils.haversineKm(lat, lon, a.lat(), a.lon());
                if (km < best) { best = km; near = a; }
            }
        }
        if (near != null && best < 3) {
            return new GeoPlace(near.name(), near.city() + ", " + near.name() + " yaxınlığı", lat, lon, near.city(), near.name(),
                    GeoPlace.Precision.AREA, "DIRECTORY");
        }
        return new GeoPlace("Seçilmiş nöqtə", String.format(java.util.Locale.ROOT, "%.5f, %.5f", lat, lon), lat, lon,
                null, null, GeoPlace.Precision.ADDRESS, "MAP");
    }

    public List<Area> areas(String city) {
        return areas.areas(city);
    }

    /**
     * Köməkçi üçün: şəhər + (istəyə bağlı) məhəllə + (istəyə bağlı) küçə → ən dəqiq nöqtə.
     * Şəhər siyahıda yoxdursa null.
     */
    public GeoPlace resolve(String city, String area, String address) {
        GeoPlace p = doResolve(city, area, address);
        // Grafana: köməkçinin ünvanları hansı dəqiqliklə tapdığı (CITY çoxdursa məhəllə siyahısı genişlənməlidir)
        Metrics.counter("freight.geo.resolved", "precision", p == null ? "UNKNOWN_CITY" : p.precision().name()).increment();
        return p;
    }

    private GeoPlace doResolve(String city, String area, String address) {
        // Müştəri Google Maps linki və ya koordinat veribsə — ən dəqiq mənbə, şəhər adı lazım deyil
        for (String t : new String[] {address, area}) {
            Optional<GeoPlace> link = fromLink(t);
            if (link.isPresent()) {
                GeoPlace p = link.get();
                String placeCity = p.city() != null ? p.city() : CityDirectory.coords(city) != null ? city : null;
                String addr = placeCity != null && p.address() != null && !p.address().contains(placeCity)
                        ? placeCity + ", " + p.address() : p.address();
                return new GeoPlace(p.label(), addr, p.lat(), p.lon(), placeCity, p.area(), p.precision(), p.source());
            }
        }
        double[] c = CityDirectory.coords(city);
        if (c == null) return null;
        String areaText = blank(area) ? null : area.trim();
        String addr = blank(address) ? null : address.trim();

        // 1) məhəllə (siyahıdan və ya OSM-dən)
        GeoPlace areaPlace = null;
        if (areaText != null) {
            areaPlace = areas.find(city, areaText).flatMap(this::areaPlace).orElse(null);
            if (areaPlace == null) {
                areaPlace = osm.search(areaText + ", " + city, 1).stream()
                        .filter(p -> near(p, c)).findFirst()
                        .map(p -> new GeoPlace(areaText, city + ", " + areaText, p.lat(), p.lon(), city, areaText,
                                GeoPlace.Precision.AREA, "OSM"))
                        .orElse(null);
            }
        }
        // Ünvanın özü məhəllə adıdırsa ("Əhmədli"), məhəllə kimi qəbul et
        if (areaPlace == null && addr != null) {
            areaPlace = areas.find(city, addr).flatMap(this::areaPlace).orElse(null);
            if (areaPlace != null) addr = null;
        }

        // 2) küçə/bina
        if (addr != null) {
            String q = addr + (areaText != null ? ", " + areaText : "") + ", " + city;
            GeoPlace anchor = areaPlace;
            Optional<GeoPlace> hit = osm.search(q, 3).stream()
                    .filter(p -> near(p, c))
                    .filter(p -> anchor == null || GeoUtils.haversineKm(p.lat(), p.lon(), anchor.lat(), anchor.lon()) < 8)
                    .filter(p -> p.precision() == GeoPlace.Precision.ADDRESS)
                    .findFirst();
            if (hit.isPresent()) {
                GeoPlace p = hit.get();
                String full = join(city, areaText != null ? areaText : p.area(), addr);
                return new GeoPlace(addr, full, p.lat(), p.lon(), city, areaText != null ? areaText : p.area(),
                        GeoPlace.Precision.ADDRESS, "OSM");
            }
        }
        if (areaPlace != null) {
            String full = join(city, areaPlace.area(), addr);
            return new GeoPlace(areaPlace.label(), full, areaPlace.lat(), areaPlace.lon(), city, areaPlace.area(),
                    GeoPlace.Precision.AREA, areaPlace.source());
        }
        return new GeoPlace(city, join(city, areaText, addr), c[0], c[1], city, areaText, GeoPlace.Precision.CITY, "CITY");
    }

    private Optional<GeoPlace> areaPlace(Area a) {
        if (a.hasCoords()) {
            return Optional.of(new GeoPlace(a.name(), a.city() + ", " + a.name(), a.lat(), a.lon(), a.city(), a.name(),
                    GeoPlace.Precision.AREA, "DIRECTORY"));
        }
        double[] c = CityDirectory.coords(a.city());
        return osm.search(a.name() + ", " + a.city(), 1).stream()
                .filter(p -> c == null || near(p, c)).findFirst()
                .map(p -> new GeoPlace(a.name(), a.city() + ", " + a.name(), p.lat(), p.lon(), a.city(), a.name(),
                        GeoPlace.Precision.AREA, "OSM"));
    }

    private static boolean near(GeoPlace p, double[] city) {
        return GeoUtils.haversineKm(p.lat(), p.lon(), city[0], city[1]) <= MAX_KM_FROM_CITY;
    }

    private static String join(String city, String area, String addr) {
        StringBuilder sb = new StringBuilder(city);
        if (!blank(area) && (addr == null || !Az.norm(addr).contains(Az.norm(area)))) sb.append(", ").append(area);
        if (!blank(addr)) sb.append(", ").append(addr);
        return sb.toString();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
