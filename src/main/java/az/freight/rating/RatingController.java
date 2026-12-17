package az.freight.rating;

import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Müştəri çatdırılmış sifarişi qiymətləndirir; dispetçer rəyləri və sürücülərin balını görür. */
@RestController
public class RatingController {

    private final RatingService service;

    public RatingController(RatingService service) {
        this.service = service;
    }

    public record RateRequest(@Min(1) @Max(5) int stars, @Size(max = 1000) String comment) { }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PutMapping("/api/customer/orders/{id}/rating")
    public ResponseEntity<ApiResponse<RatingService.RatingDto>> rate(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                                    @Valid @RequestBody RateRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Təşəkkür edirik!", service.rate(c, id, req.stars(), req.comment())));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/orders/{id}/rating")
    public ResponseEntity<ApiResponse<RatingService.RatingDto>> mine(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.mine(c, id)));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/order/{id}/rating")
    public ResponseEntity<ApiResponse<RatingService.RatingDto>> forOrder(@PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.get(id)));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/ratings")
    public ResponseEntity<ApiResponse<java.util.List<RatingService.Row>>> list(@RequestParam(required = false) Integer maxStars,
                                                                              @RequestParam(required = false) Long driverId,
                                                                              @RequestParam(defaultValue = "0") int page,
                                                                              @RequestParam(defaultValue = "20") int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        RatingService.Page result = service.list(maxStars, driverId, p, s);
        return ResponseEntity.ok(ApiResponse.page(result.rows(), p, s, result.total()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/ratings/summary")
    public ResponseEntity<ApiResponse<RatingService.Summary>> summary() {
        return ResponseEntity.ok(ApiResponse.ok(service.summary()));
    }
}
