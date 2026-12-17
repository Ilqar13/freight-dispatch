package az.freight.tracking;

import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TrackingController {

    private final TrackingService service;

    public TrackingController(TrackingService service) {
        this.service = service;
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/orders/{id}/tracking")
    public ResponseEntity<ApiResponse<TrackingService.TrackingDto>> track(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.forCustomer(c, id)));
    }
}
