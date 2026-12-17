package az.freight.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import az.freight.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Epoint imzası, ödəniş səhifəsi sorğusu və bildirişin yoxlanması (şəbəkəsiz). */
class EpointGatewayTest {

    private final ObjectMapper json = new ObjectMapper();
    private final PaymentsProperties props = new PaymentsProperties("epoint", "", "https://app.test/ok", "https://app.test/fail",
            new PaymentsProperties.Epoint("i000000001", "test-private", "https://epoint.test"));

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void signatureIsBase64OfRawSha1() {
        // sha1("k" + "data" + "k") — 20 bayt, base64: 28 simvol
        String sig = EpointGateway.sign("k", "data");
        assertThat(Base64.getDecoder().decode(sig)).hasSize(20);
        assertThat(sig).isEqualTo(EpointGateway.sign("k", "data")).isNotEqualTo(EpointGateway.sign("x", "data"));
    }

    @Test
    void callbackWithValidSignatureIsAccepted() {
        EpointGateway gw = new EpointGateway(props, json, RestClient.builder());
        String data = b64("{\"order_id\":\"FD7-ABC\",\"status\":\"success\",\"transaction\":\"te001\",\"amount\":125.5}");
        var r = gw.parse(data, EpointGateway.sign("test-private", data)).orElseThrow();
        assertThat(r.reference()).isEqualTo("FD7-ABC");
        assertThat(r.success()).isTrue();
        assertThat(r.amount()).isEqualTo(125.5);
        assertThat(r.providerRef()).isEqualTo("te001");

        String failed = b64("{\"order_id\":\"FD7-ABC\",\"status\":\"failed\",\"message\":\"Kart rədd edildi\"}");
        var f = gw.parse(failed, EpointGateway.sign("test-private", failed)).orElseThrow();
        assertThat(f.success()).isFalse();
        assertThat(f.message()).isEqualTo("Kart rədd edildi");
    }

    @Test
    void forgedOrBrokenCallbackIsRejected() {
        EpointGateway gw = new EpointGateway(props, json, RestClient.builder());
        String data = b64("{\"order_id\":\"FD7-ABC\",\"status\":\"success\"}");
        assertThat(gw.parse(data, EpointGateway.sign("wrong-key", data))).isEmpty();
        assertThat(gw.parse(data, null)).isEmpty();
        assertThat(gw.parse(null, "x")).isEmpty();
        String garbage = "bm90LWpzb24=";   // "not-json"
        assertThat(gw.parse(garbage, EpointGateway.sign("test-private", garbage))).isEmpty();
    }

    @Test
    void startSendsSignedRequestAndReturnsRedirect() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://epoint.test/api/1/request")).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("signature=")))
                .andRespond(withSuccess("{\"status\":\"success\",\"redirect_url\":\"https://epoint.test/pay/1\",\"transaction\":\"te9\"}",
                        MediaType.APPLICATION_JSON));
        EpointGateway gw = new EpointGateway(props, json, builder);
        Payment p = new Payment();
        p.setAmount(99.9);
        p.setReference("FD1-XYZ");
        PaymentGateway.Checkout c = gw.start(p, "Yükdaşıma 166-2026-00001");
        assertThat(c.url()).isEqualTo("https://epoint.test/pay/1");
        assertThat(c.providerRef()).isEqualTo("te9");
        assertThat(gw.name()).isEqualTo("EPOINT");
        server.verify();
    }

    @Test
    void providerErrorsBecome502() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://epoint.test/api/1/request"))
                .andRespond(withSuccess("{\"status\":\"error\",\"message\":\"bad key\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://epoint.test/api/1/request")).andRespond(withServerError());
        EpointGateway gw = new EpointGateway(props, json, builder);
        Payment p = new Payment();
        p.setAmount(10);
        p.setReference("FD1-1");
        assertThatThrownBy(() -> gw.start(p, "x")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gw.start(p, "x")).isInstanceOf(ApiException.class);
    }

    @Test
    void propertiesHaveSafeDefaults() {
        PaymentsProperties d = new PaymentsProperties(null, "https://api.test/", null, null, null);
        assertThat(d.provider()).isEqualTo("none");
        assertThat(d.publicUrl()).isEqualTo("https://api.test");
        assertThat(d.successUrl()).isEqualTo("/?payment=success");
        assertThat(d.epoint().configured()).isFalse();
        assertThat(d.epoint().url()).isEqualTo("https://epoint.az");
        assertThat(new DevGateway(d).start(new Payment(), "x").url()).startsWith("https://api.test/api/payments/dev/");
    }
}
