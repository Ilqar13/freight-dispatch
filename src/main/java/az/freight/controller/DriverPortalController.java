package az.freight.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.dto.ApiResponse;
import az.freight.dto.AssignmentDto;
import az.freight.dto.BreakdownRequest;
import az.freight.dto.DriverDto;
import az.freight.dto.DriverLoginRequest;
import az.freight.dto.DriverLoginResponse;
import az.freight.dto.DriverOrderDto;
import az.freight.dto.IncidentDto;
import az.freight.dto.PositionUpdateDto;
import az.freight.entity.Driver;
import az.freight.service.DriverAuthService;
import az.freight.service.DriverPortalService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Sürücü portalı API-si. Giriş istisna olmaqla hamısı X-Driver-Token tələb edir. */
@RestController
@PreAuthorize("hasRole('DRIVER')")
@RequestMapping("/api/driver")
@RequiredArgsConstructor
public class DriverPortalController {

    private final DriverAuthService auth;
    private final DriverPortalService portal;

    @PreAuthorize("permitAll()")
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<DriverLoginResponse>> login(@Valid @RequestBody DriverLoginRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(auth.login(req)));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestHeader(AuthAttributes.DRIVER_HEADER) String token) {
        auth.logout(token);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<DriverDto>> me(@AuthenticationPrincipal Driver driver) {
        return ResponseEntity.ok(ApiResponse.ok(auth.toDto(driver)));
    }

    @GetMapping("/orders")
    public ResponseEntity<ApiResponse<List<DriverOrderDto>>> mine(
            @AuthenticationPrincipal Driver driver) {
        return ResponseEntity.ok(ApiResponse.ok(portal.myOrders(driver)));
    }

    /** Daşıdığım bütün yüklər (tarixçə), səhifə-səhifə. */
    @GetMapping("/orders/history")
    public ResponseEntity<ApiResponse<List<DriverOrderDto>>> history(
            @AuthenticationPrincipal Driver driver,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var r = portal.history(driver, page, size);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }

    @GetMapping("/orders/available")
    public ResponseEntity<ApiResponse<List<DriverOrderDto>>> available(
            @AuthenticationPrincipal Driver driver) {
        return ResponseEntity.ok(ApiResponse.ok(portal.available(driver)));
    }

    @GetMapping("/orders/{id}")
    public ResponseEntity<ApiResponse<DriverOrderDto>> detail(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(portal.detail(driver, id)));
    }

    @PostMapping("/orders/{id}/accept")
    public ResponseEntity<ApiResponse<AssignmentDto>> accept(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok("Accepted", portal.accept(driver, id)));
    }

    /** Avtopilotun verdiyi reysi qəbul et (müddət: assignment.confirmDeadline). İmtina — /release. */
    @PostMapping("/orders/{id}/confirm")
    public ResponseEntity<ApiResponse<Void>> confirm(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        portal.confirm(driver, id);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @PostMapping("/orders/{id}/start")
    public ResponseEntity<ApiResponse<Void>> start(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        portal.start(driver, id);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @PostMapping("/orders/{id}/deliver")
    public ResponseEntity<ApiResponse<Void>> deliver(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        portal.deliver(driver, id);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @PostMapping("/orders/{id}/release")
    public ResponseEntity<ApiResponse<Void>> release(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id,
            @RequestParam(required = false) String reason) {
        portal.release(driver, id, reason);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    /** Texniki problem: maşın dayanır, sistem avtomatik əvəzedici boş maşın çağırır. */
    @PostMapping("/orders/{id}/breakdown")
    public ResponseEntity<ApiResponse<IncidentDto>> breakdown(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id,
            @Valid @RequestBody BreakdownRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Reported", portal.reportBreakdown(driver, id, req)));
    }

    /** Əvəzedici sürücü nasazlıq nöqtəsində yükü götürdü. */
    @PostMapping("/orders/{id}/pickup")
    public ResponseEntity<ApiResponse<Void>> pickup(
            @AuthenticationPrincipal Driver driver, @PathVariable Long id) {
        portal.cargoPickedUp(driver, id);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    /** Telefonun GPS-i: { lat, lon }. Tətbiq açıq olanda 1–2 dəqiqədən bir (və ya 200 m hərəkətdə) göndərilir. */
    @PostMapping("/position")
    public ResponseEntity<ApiResponse<Void>> position(@AuthenticationPrincipal Driver driver,
                                                      @Valid @RequestBody PositionUpdateDto body) {
        portal.updatePosition(driver, body);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @PostMapping("/truck/repaired")
    public ResponseEntity<ApiResponse<Void>> repaired(@AuthenticationPrincipal Driver driver) {
        portal.truckRepaired(driver);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }
}
