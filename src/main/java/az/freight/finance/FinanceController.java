package az.freight.finance;

import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import az.freight.entity.StaffUser;
import az.freight.enums.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hesablar. Dispetçer: siyahı, borc xülasəsi, borclular, hesabın detalı (PDF üçün), ödəniş qeydi və ləğvi, qiymət.
 * Rekvizitləri yalnız admin dəyişir. Müştəri: öz hesabları və borcu.
 */
@RestController
public class FinanceController {

    private final FinanceService service;

    public FinanceController(FinanceService service) {
        this.service = service;
    }

    // ------------------------------------------------------------ dispetçer

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/finance/invoices")
    public ResponseEntity<ApiResponse<List<FinanceService.InvoiceRow>>> invoices(@RequestParam(defaultValue = "OPEN") String filter,
                                                                                @RequestParam(required = false) Long customerId,
                                                                                @RequestParam(required = false) String q,
                                                                                @RequestParam(defaultValue = "0") int page,
                                                                                @RequestParam(defaultValue = "20") int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        FinanceService.Page result = service.invoices(filter, customerId, q, p, s);
        return ResponseEntity.ok(ApiResponse.page(result.rows(), p, s, result.total()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/finance/summary")
    public ResponseEntity<ApiResponse<FinanceService.Summary>> summary() {
        return ResponseEntity.ok(ApiResponse.ok(service.summary()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/finance/debtors")
    public ResponseEntity<ApiResponse<List<FinanceService.Debtor>>> debtors() {
        return ResponseEntity.ok(ApiResponse.ok(service.debtors()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/finance/invoices/{orderId}")
    public ResponseEntity<ApiResponse<FinanceService.InvoiceDetail>> detail(@PathVariable long orderId) {
        return ResponseEntity.ok(ApiResponse.ok(service.detail(orderId)));
    }

    public record PaymentRequest(@NotNull @Positive Double amount, @NotNull PaymentMethod method, LocalDate paidOn,
                                 @Size(max = 300) String note) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/finance/invoices/{orderId}/payments")
    public ResponseEntity<ApiResponse<FinanceService.InvoiceDetail>> pay(@AuthenticationPrincipal StaffUser me, @PathVariable long orderId,
                                                                       @Valid @RequestBody PaymentRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Ödəniş qeyd olundu",
                service.addPayment(orderId, req.method(), req.amount(), req.paidOn(), req.note(), actor(me))));
    }

    public record PriceRequest(@NotNull @Positive Double price) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PutMapping("/api/finance/invoices/{orderId}/price")
    public ResponseEntity<ApiResponse<FinanceService.InvoiceDetail>> price(@AuthenticationPrincipal StaffUser me, @PathVariable long orderId,
                                                                         @Valid @RequestBody PriceRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Qiymət yeniləndi", service.setPrice(orderId, req.price(), actor(me))));
    }

    public record VoidRequest(@NotBlank @Size(max = 300) String reason) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/finance/invoices/{orderId}/payments/{paymentId}/void")
    public ResponseEntity<ApiResponse<FinanceService.InvoiceDetail>> voidPayment(@AuthenticationPrincipal StaffUser me,
                                                                               @PathVariable long orderId, @PathVariable long paymentId,
                                                                               @Valid @RequestBody VoidRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Ödəniş ləğv olundu", service.voidPayment(orderId, paymentId, req.reason(), actor(me))));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/finance/settings")
    public ResponseEntity<ApiResponse<FinanceService.Settings>> settings() {
        return ResponseEntity.ok(ApiResponse.ok(service.settings()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/api/finance/settings")
    public ResponseEntity<ApiResponse<FinanceService.Settings>> saveSettings(@AuthenticationPrincipal StaffUser me,
                                                                           @RequestBody FinanceService.Settings req) {
        return ResponseEntity.ok(ApiResponse.ok("Saxlanıldı", service.saveSettings(req, actor(me))));
    }

    // ------------------------------------------------------------ müştəri

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/invoices")
    public ResponseEntity<ApiResponse<List<FinanceService.InvoiceRow>>> mine(@AuthenticationPrincipal Customer c,
                                                                            @RequestParam(defaultValue = "0") int page,
                                                                            @RequestParam(defaultValue = "20") int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        FinanceService.Page result = service.invoicesOf(c, p, s);
        return ResponseEntity.ok(ApiResponse.page(result.rows(), p, s, result.total()));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/invoices/summary")
    public ResponseEntity<ApiResponse<FinanceService.Summary>> mySummary(@AuthenticationPrincipal Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(service.summaryOf(c)));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/invoices/{orderId}")
    public ResponseEntity<ApiResponse<FinanceService.InvoiceDetail>> myInvoice(@AuthenticationPrincipal Customer c, @PathVariable long orderId) {
        return ResponseEntity.ok(ApiResponse.ok(service.detailOf(c, orderId)));
    }

    private static String actor(StaffUser me) {
        return me == null ? "STAFF" : me.getFullName();
    }
}
