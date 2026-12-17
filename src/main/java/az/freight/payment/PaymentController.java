package az.freight.payment;

import az.freight.dto.ApiResponse;
import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.entity.StaffUser;
import az.freight.enums.PaymentMethod;
import az.freight.mapper.OrderMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Müştəri: kartla ödəmə və borc. Dispetçer: qiymət, nağd/köçürmə qeydi, tarixçə. */
@RestController
public class PaymentController {

    private final PaymentService service;
    private final OrderMapper mapper;

    public PaymentController(PaymentService service, OrderMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    // ------------------------------------------------------------ müştəri

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping("/api/customer/orders/{id}/pay")
    public ResponseEntity<ApiResponse<PaymentService.Link>> pay(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.startCard(c, id)));
    }

    public record SummaryDto(double total, double overdue, int termsDays, String currency, boolean cardEnabled,
                             List<az.freight.pricing.CustomerLedger.Unpaid> orders) { }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/payments/summary")
    public ResponseEntity<ApiResponse<SummaryDto>> summary(@AuthenticationPrincipal Customer c) {
        PaymentService.Summary s = service.summary(c);
        return ResponseEntity.ok(ApiResponse.ok(new SummaryDto(s.total(), s.overdue(), s.termsDays(), s.currency(),
                service.cardEnabled(), s.orders())));
    }

    // ------------------------------------------------------------ dispetçer

    public record PriceRequest(@NotNull @Positive Double price, @Size(max = 200) String reason) { }

    public record ManualPayment(@NotNull PaymentMethod method, @Positive Double amount, @Size(max = 300) String note) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PutMapping("/api/order/{id}/price")
    public ResponseEntity<ApiResponse<OrderDto>> price(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                      @Valid @RequestBody PriceRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Qiymət yeniləndi",
                mapper.toDto(service.setPrice(id, req.price(), req.reason(), actor(me)))));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/order/{id}/payments")
    public ResponseEntity<ApiResponse<PaymentDto>> record(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                         @Valid @RequestBody ManualPayment req) {
        return ResponseEntity.ok(ApiResponse.ok("Ödəniş qeyd olundu",
                PaymentDto.of(service.recordManual(id, req.method(), req.amount(), req.note(), actor(me)))));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/order/{id}/payments")
    public ResponseEntity<ApiResponse<List<PaymentDto>>> history(@PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.history(id).stream().map(PaymentDto::of).toList()));
    }

    private static String actor(StaffUser me) {
        return me == null ? "STAFF" : me.getFullName();
    }
}
