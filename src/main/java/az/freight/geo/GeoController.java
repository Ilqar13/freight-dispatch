package az.freight.geo;

import az.freight.dto.ApiResponse;
import az.freight.exception.ApiException;
import az.freight.scale.HitCounter;
import io.micrometer.core.instrument.Metrics;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Xəritə üçün: ünvan axtarışı, koordinatdan ünvan, şəhərin məhəllələri. Dispetçer ({@code /api/geo}) və müştəri
 * ({@code /api/customer/geo}) eyni məntiqi işlədir. İstifadəçi başına dəqiqədə 60 sorğu — OpenStreetMap-in ictimai
 * serverini qorumaq üçün (onsuz da saniyədə 1-dən çox getmir, nəticələr keşlənir).
 */
@RestController
public class GeoController {

    private final GeoService geo;
    private final HitCounter counter;

    public GeoController(GeoService geo, HitCounter counter) {
        this.geo = geo;
        this.counter = counter;
    }

    // ---------------------------------------------------------------- dispetçer

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/geo/search")
    public ResponseEntity<ApiResponse<List<GeoPlace>>> search(@RequestParam String q, @RequestParam(required = false) String city,
                                                              @RequestParam(defaultValue = "8") int limit, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(doSearch(q, city, limit, auth)));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/geo/reverse")
    public ResponseEntity<ApiResponse<GeoPlace>> reverse(@RequestParam double lat, @RequestParam double lon, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(doReverse(lat, lon, auth)));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/geo/areas")
    public ResponseEntity<ApiResponse<List<AreaDirectory.Area>>> areas(@RequestParam String city) {
        return ResponseEntity.ok(ApiResponse.ok(geo.areas(city)));
    }

    // ---------------------------------------------------------------- müştəri

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/geo/search")
    public ResponseEntity<ApiResponse<List<GeoPlace>>> customerSearch(@RequestParam String q, @RequestParam(required = false) String city,
                                                                      @RequestParam(defaultValue = "8") int limit, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(doSearch(q, city, limit, auth)));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/geo/reverse")
    public ResponseEntity<ApiResponse<GeoPlace>> customerReverse(@RequestParam double lat, @RequestParam double lon, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(doReverse(lat, lon, auth)));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/geo/areas")
    public ResponseEntity<ApiResponse<List<AreaDirectory.Area>>> customerAreas(@RequestParam String city) {
        return ResponseEntity.ok(ApiResponse.ok(geo.areas(city)));
    }

    // ----------------------------------------------------------------

    private List<GeoPlace> doSearch(String q, String city, int limit, Authentication auth) {
        throttle(auth);
        if (q == null || q.trim().length() < 2) return List.of();
        if (q.length() > 200) throw new ApiException(HttpStatus.BAD_REQUEST, "Axtarış mətni çox uzundur");
        return geo.search(q.trim(), city, Math.max(1, Math.min(limit, 10)));
    }

    private GeoPlace doReverse(double lat, double lon, Authentication auth) {
        throttle(auth);
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) throw new ApiException(HttpStatus.BAD_REQUEST, "Koordinat yanlışdır");
        return geo.reverse(lat, lon);
    }

    private void throttle(Authentication auth) {
        String who = auth == null ? "anon" : auth.getName();
        if (counter.hit("geo:" + who, Duration.ofMinutes(1)) > 60) {
            Metrics.counter("freight.geo.throttled").increment();
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çox sayda axtarış, bir dəqiqə gözləyin");
        }
    }
}
