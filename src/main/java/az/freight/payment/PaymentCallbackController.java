package az.freight.payment;

import az.freight.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * Provayderin serverdən-serverə bildirişi və lokal sınaq səhifəsi. Giriş tokeni yoxdur: etibar imzadan gəlir
 * (Epoint) və ya ümumiyyətlə yoxdur (dev — yalnız lokal, prod-da qoşulmur).
 */
@RestController
public class PaymentCallbackController {

    private static final Logger log = LoggerFactory.getLogger(PaymentCallbackController.class);

    private final ActiveGateway gateway;
    private final PaymentService service;
    private final PaymentRepository payments;
    private final PaymentsProperties props;

    public PaymentCallbackController(ActiveGateway gateway, PaymentService service, PaymentRepository payments,
                                     PaymentsProperties props) {
        this.gateway = gateway;
        this.service = service;
        this.payments = payments;
        this.props = props;
    }

    /** Epoint kabinetində "result_url": https://&lt;domen&gt;/api/payments/epoint/result */
    @PreAuthorize("permitAll()")
    @PostMapping(value = "/api/payments/epoint/result", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> epoint(@RequestParam(required = false) String data,
                                         @RequestParam(required = false) String signature) {
        if (!(gateway.get().orElse(null) instanceof EpointGateway epoint)) return ResponseEntity.notFound().build();
        return epoint.parse(data, signature).map(r -> {
            service.complete(r);
            return ResponseEntity.ok("OK");
        }).orElseGet(() -> {
            log.warn("Epoint bildirişinin imzası düz deyil — rədd edildi");
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("bad signature");
        });
    }

    // ------------------------------------------------------------ lokal sınaq (payments.provider=dev)

    @PreAuthorize("permitAll()")
    @GetMapping(value = "/api/payments/dev/{ref}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> devPage(@PathVariable String ref) {
        requireDev();
        Payment p = payments.findByReference(ref).orElseThrow(() -> ResourceNotFoundException.of("Ödəniş", ref));
        String amount = String.format(Locale.ROOT, "%.2f %s", p.getAmount(), HtmlUtils.htmlEscape(p.getCurrency()));
        String action = props.publicUrl() + "/api/payments/dev/" + HtmlUtils.htmlEscape(ref) + "/complete";
        String state = Payment.PENDING.equals(p.getStatus()) ? "" : "<p><b>Bu ödəniş artıq bağlanıb: "
                + HtmlUtils.htmlEscape(p.getStatus()) + "</b></p>";
        String html = """
                <!doctype html><html lang="az"><head><meta charset="utf-8"><title>Sınaq ödənişi</title>
                <meta name="viewport" content="width=device-width,initial-scale=1"></head><body>
                <h1>Sınaq ödənişi</h1>
                <p>Bu, <b>saxta</b> ödəniş səhifəsidir (payments.provider=dev). Həqiqi kart və pul yoxdur.</p>
                <p>Məbləğ: <b>%s</b><br>Ödəniş: %s</p>%s
                <form method="post" action="%s?ok=true"><button type="submit">✅ Ödə</button></form>
                <p></p>
                <form method="post" action="%s?ok=false"><button type="submit">❌ İmtina</button></form>
                </body></html>""".formatted(amount, HtmlUtils.htmlEscape(ref), state, action, action);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }

    @PreAuthorize("permitAll()")
    @PostMapping("/api/payments/dev/{ref}/complete")
    public ResponseEntity<Void> devComplete(@PathVariable String ref, @RequestParam boolean ok) {
        requireDev();
        Payment p = payments.findByReference(ref).orElseThrow(() -> ResourceNotFoundException.of("Ödəniş", ref));
        service.complete(new PaymentGateway.Result(ref, ok, p.getAmount(), "DEV-" + ref, ok ? "sınaq: ödənildi" : "sınaq: imtina"));
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(ok ? props.successUrl() : props.errorUrl())).build();
    }

    private void requireDev() {
        if (!(gateway.get().orElse(null) instanceof DevGateway)) throw ResourceNotFoundException.of("Səhifə", "dev");
    }
}
