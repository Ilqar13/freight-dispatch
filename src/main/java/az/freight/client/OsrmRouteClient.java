package az.freight.client;

import az.freight.config.RoutingProperties;
import az.freight.dto.RouteInfo;
import az.freight.util.GeoUtils;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Real yol məsafəsi: OSRM serveri. routing.provider=osrm olduqda aktivləşir.
 *
 * <p>OSRM cavab vermirsə təyinat dayanmır: qısa vaxt limiti, xətada düz xətt × əmsal (Haversine) ilə təxmin, və
 * ardıcıl xətalardan sonra bir dəqiqəlik "fasilə" — sıralamada 50 maşın varsa 50 dəfə timeout gözlənilməsin.
 */
@Component
@ConditionalOnProperty(name = "routing.provider", havingValue = "osrm")
public class OsrmRouteClient implements RouteClient {

    private static final Logger log = LoggerFactory.getLogger(OsrmRouteClient.class);
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    static final long PAUSE_MS = 60_000;

    private final RestClient rest;
    private final RoutingProperties props;
    private volatile long pausedUntil;

    @Autowired
    public OsrmRouteClient(RoutingProperties props) {
        this(props, defaultClient(props.osrmUrl()));
    }

    OsrmRouteClient(RoutingProperties props, RestClient rest) {
        this.props = props;
        this.rest = rest;
    }

    private static RestClient defaultClient(String baseUrl) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(CONNECT_TIMEOUT);
        f.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
    }

    @Override
    public RouteInfo route(double fromLat, double fromLon, double toLat, double toLon) {
        if (System.currentTimeMillis() < pausedUntil) return estimate(fromLat, fromLon, toLat, toLon);
        try {
            JsonNode json = rest.get()
                    .uri("/route/v1/driving/{a},{b};{c},{d}?overview=false", fromLon, fromLat, toLon, toLat)
                    .retrieve()
                    .body(JsonNode.class);
            if (json == null || !"Ok".equals(json.path("code").asText())) {
                // NoRoute və s.: server işləyir, sadəcə bu cüt üçün yol tapmadı — fasilə lazım deyil
                return estimate(fromLat, fromLon, toLat, toLon);
            }
            JsonNode r = json.path("routes").path(0);
            return new RouteInfo(r.path("distance").asDouble() / 1000.0, r.path("duration").asDouble() / 3600.0);
        } catch (RuntimeException e) {
            pausedUntil = System.currentTimeMillis() + PAUSE_MS;
            log.warn("OSRM cavab vermədi ({}), 1 dəqiqəlik təxmini məsafə (Haversine) işlədilir", e.toString());
            return estimate(fromLat, fromLon, toLat, toLon);
        }
    }

    private RouteInfo estimate(double fromLat, double fromLon, double toLat, double toLon) {
        double km = GeoUtils.haversineKm(fromLat, fromLon, toLat, toLon) * props.roadFactor();
        return new RouteInfo(km, km / props.averageSpeedKmh());
    }
}
