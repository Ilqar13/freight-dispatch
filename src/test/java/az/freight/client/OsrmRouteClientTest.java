package az.freight.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import az.freight.config.RoutingProperties;
import az.freight.dto.RouteInfo;
import az.freight.util.GeoUtils;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** OSRM cavab verməsə təyinat dayanmamalıdır: təxmini məsafə + bir dəqiqəlik fasilə. */
class OsrmRouteClientTest {

    private static final RoutingProperties PROPS = new RoutingProperties("osrm", "http://osrm.test", 1.3, 60);
    private MockRestServiceServer server;
    private OsrmRouteClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder b = RestClient.builder().baseUrl("http://osrm.test");
        server = MockRestServiceServer.bindTo(b).ignoreExpectOrder(false).build();
        client = new OsrmRouteClient(PROPS, b.build());
    }

    private static double estimateKm() {
        return GeoUtils.haversineKm(40.40, 49.86, 40.68, 46.36) * 1.3;
    }

    @Test
    void usesRealRouteWhenOsrmAnswers() {
        server.expect(once(), requestTo(org.hamcrest.Matchers.containsString("/route/v1/driving/")))
                .andRespond(withSuccess("{\"code\":\"Ok\",\"routes\":[{\"distance\":365000,\"duration\":16200}]}",
                        MediaType.APPLICATION_JSON));
        RouteInfo r = client.route(40.40, 49.86, 40.68, 46.36);
        assertThat(r.km()).isEqualTo(365.0);
        assertThat(r.hours()).isEqualTo(4.5);
        server.verify();
    }

    @Test
    void noRouteFallsBackWithoutPausing() {
        server.expect(once(), requestTo(org.hamcrest.Matchers.containsString("/route/")))
                .andRespond(withSuccess("{\"code\":\"NoRoute\"}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(org.hamcrest.Matchers.containsString("/route/")))
                .andRespond(withSuccess("{\"code\":\"Ok\",\"routes\":[{\"distance\":1000,\"duration\":60}]}", MediaType.APPLICATION_JSON));
        assertThat(client.route(40.40, 49.86, 40.68, 46.36).km()).isCloseTo(estimateKm(), org.assertj.core.data.Offset.offset(0.01));
        assertThat(client.route(40.40, 49.86, 40.68, 46.36).km()).isEqualTo(1.0);   // server yenə soruşulur
        server.verify();
    }

    @Test
    void failureFallsBackAndPausesFurtherCalls() {
        server.expect(once(), requestTo(org.hamcrest.Matchers.containsString("/route/")))
                .andRespond(req -> {
                    throw new SocketTimeoutException("Read timed out");
                });
        RouteInfo first = client.route(40.40, 49.86, 40.68, 46.36);
        RouteInfo second = client.route(40.40, 49.86, 40.68, 46.36);   // fasilə: OSRM-ə getmir
        assertThat(first.km()).isCloseTo(estimateKm(), org.assertj.core.data.Offset.offset(0.01));
        assertThat(second.hours()).isCloseTo(estimateKm() / 60, org.assertj.core.data.Offset.offset(0.001));
        server.verify();                                               // yalnız bir çağırış oldu
    }

    @Test
    void serverErrorAlsoFallsBack() {
        server.expect(once(), requestTo(org.hamcrest.Matchers.containsString("/route/"))).andRespond(withServerError());
        assertThat(client.route(40.40, 49.86, 40.68, 46.36).km()).isCloseTo(estimateKm(), org.assertj.core.data.Offset.offset(0.01));
    }
}
