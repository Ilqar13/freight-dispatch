package az.freight.service;

import az.freight.scale.HitCounter;
import az.freight.util.GeoUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sürücü tətbiqindən gələn GPS-in ağlabatanlıq yoxlaması. Avtopilot maşını mövqeyə görə seçir — saxta və ya
 * xətalı koordinat (Bakıdan Naxçıvana 1 saniyəyə "tullanmaq") yanlış maşının təyininə səbəb olardı.
 *
 * <ul>
 *   <li><b>Tezlik:</b> maşın başına saniyədə 1 yeniləmə; artığı sakitcə atılır (tətbiq xəta görmür).</li>
 *   <li><b>Sürət:</b> sürücünün ƏVVƏLKİ GPS nöqtəsindən {@code gps.max-speed-kmh}-dan (200) sürətli və 1 km-dən
 *       uzaq — rədd, jurnala. Müqayisə yalnız sürücünün öz nöqtələri arasındadır: dispetçerin əl ilə qoyduğu və ya
 *       maşın yaradılanda verilən təxmini yer əsas götürülmür (ilk GPS nöqtəsi həmişə qəbul olunur).</li>
 *   <li><b>Öz-özünə düzəlmə:</b> əvvəlki nöqtə yanlış idisə (GPS səhv nöqtə verib), həqiqi yeni yer ardıcıl rədd
 *       olunardı. 10 dəqiqə ərzində bir-birinə yaxın (2 km) 3 rədd — yeni yer qəbul olunur və bu da jurnala yazılır.</li>
 * </ul>
 */
@Component
public class GpsGuard {

    public enum Verdict { ACCEPT, THROTTLED, REJECTED, ACCEPTED_AFTER_JUMP }

    public record Result(Verdict verdict, double distanceKm, double speedKmh) { }

    static final double MIN_JUMP_KM = 1.0;
    static final double CLUSTER_KM = 2.0;
    static final int STRIKES_TO_ACCEPT = 3;
    static final Duration STRIKE_WINDOW = Duration.ofMinutes(10);

    private final HitCounter counter;
    private final Clock clock;
    private final double maxSpeedKmh;
    /** Son rədd olunan nöqtələr (maşın üzrə): yeni yer ardıcıl gəlirsə, qəbul edirik. Yaddaşda — təxmini olsa da kifayətdir. */
    private final Map<Long, Strike> strikes = new ConcurrentHashMap<>();

    /** Sürücünün son qəbul olunmuş GPS nöqtəsi (maşın üzrə, yaddaşda; server yenidən başlayanda ilk nöqtə qəbul olunur). */
    private final Map<Long, Fix> lastFix = new ConcurrentHashMap<>();

    private record Strike(double lat, double lon, int count, Instant first) { }

    private record Fix(double lat, double lon, Instant at) { }

    @Autowired
    public GpsGuard(HitCounter counter, @Value("${gps.max-speed-kmh:200}") double maxSpeedKmh) {
        this(counter, Clock.systemUTC(), maxSpeedKmh);
    }

    GpsGuard(HitCounter counter, Clock clock, double maxSpeedKmh) {
        this.counter = counter;
        this.clock = clock;
        this.maxSpeedKmh = maxSpeedKmh;
    }

    public Result check(Long truckId, double lat, double lon) {
        if (counter.hit("gps:" + truckId, Duration.ofSeconds(1)) > 1) {
            return new Result(Verdict.THROTTLED, 0, 0);
        }
        Instant now = clock.instant();
        Fix prev = lastFix.get(truckId);
        if (prev == null) return accept(truckId, lat, lon, now, 0, 0);

        double km = GeoUtils.haversineKm(prev.lat(), prev.lon(), lat, lon);
        double hours = Math.max(Duration.between(prev.at(), now).toMillis(), 1000) / 3_600_000.0;
        double kmh = km / hours;
        if (km <= MIN_JUMP_KM || kmh <= maxSpeedKmh) return accept(truckId, lat, lon, now, km, kmh);

        // Şübhəli sıçrayış: eyni yeni yer ardıcıl gəlirsə, əvvəlki nöqtə yanlış imiş
        Strike s = strikes.compute(truckId, (id, old) -> {
            boolean sameCluster = old != null
                    && Duration.between(old.first(), now).compareTo(STRIKE_WINDOW) <= 0
                    && GeoUtils.haversineKm(old.lat(), old.lon(), lat, lon) <= CLUSTER_KM;
            return sameCluster ? new Strike(lat, lon, old.count() + 1, old.first()) : new Strike(lat, lon, 1, now);
        });
        if (s.count() >= STRIKES_TO_ACCEPT) {
            Result r = accept(truckId, lat, lon, now, km, kmh);
            return new Result(Verdict.ACCEPTED_AFTER_JUMP, r.distanceKm(), r.speedKmh());
        }
        return new Result(Verdict.REJECTED, km, kmh);
    }

    private Result accept(Long truckId, double lat, double lon, Instant now, double km, double kmh) {
        strikes.remove(truckId);
        lastFix.put(truckId, new Fix(lat, lon, now));
        return new Result(Verdict.ACCEPT, km, kmh);
    }

    public double maxSpeedKmh() {
        return maxSpeedKmh;
    }
}
