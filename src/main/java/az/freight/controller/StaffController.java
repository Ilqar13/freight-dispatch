package az.freight.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.dto.ApiResponse;
import az.freight.dto.ChangePasswordDto;
import az.freight.dto.StaffDto;
import az.freight.dto.StaffLoginRequest;
import az.freight.dto.StaffLoginResponse;
import az.freight.dto.StaffUpsertDto;
import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import az.freight.factory.PageRequestFactory;
import az.freight.service.StaffAuthService;
import az.freight.service.StaffService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Dispetçer tətbiqi: giriş, öz hesabı və (admin üçün) istifadəçilərin idarəsi. */
@RestController
@PreAuthorize("hasRole('STAFF')")
@RequestMapping("/api/staff")
@RequiredArgsConstructor
public class StaffController {

    private final StaffAuthService auth;
    private final StaffService service;
    private final az.freight.service.StaffTwoFactorService twoFactor;

    public record TwoFactorCode(@jakarta.validation.constraints.NotBlank(message = "Kod tələb olunur") String code) { }

    public record TwoFactorDisable(@jakarta.validation.constraints.NotBlank(message = "Parol tələb olunur") String password,
                                   @jakarta.validation.constraints.NotBlank(message = "Kod tələb olunur") String code) { }

    @PreAuthorize("permitAll()")
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<StaffLoginResponse>> login(@Valid @RequestBody StaffLoginRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(auth.login(req)));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestHeader(value = AuthAttributes.STAFF_HEADER, required = false) String token) {
        auth.logout(token);
        return ResponseEntity.ok(ApiResponse.ok("Çıxış edildi", null));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<StaffDto>> me(@AuthenticationPrincipal StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(StaffAuthService.toDto(me)));
    }

    @PutMapping("/password")
    public ResponseEntity<ApiResponse<Void>> changePassword(@AuthenticationPrincipal StaffUser me,
                                                            @RequestHeader(AuthAttributes.STAFF_HEADER) String token,
                                                            @Valid @RequestBody ChangePasswordDto dto) {
        auth.changePassword(me, dto, token);
        return ResponseEntity.ok(ApiResponse.ok("Parol dəyişdirildi", null));
    }

    // ------------------------------------------------------------ iki mərhələli giriş (öz hesabı)

    /** Yeni açar və QR üçün otpauth:// link. Kodla təsdiqlənənə qədər aktiv deyil. */
    @PostMapping("/2fa/setup")
    public ResponseEntity<ApiResponse<az.freight.service.StaffTwoFactorService.Setup>> twoFactorSetup(
            @AuthenticationPrincipal StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(twoFactor.setup(me)));
    }

    @PostMapping("/2fa/enable")
    public ResponseEntity<ApiResponse<Void>> twoFactorEnable(@AuthenticationPrincipal StaffUser me,
                                                             @Valid @RequestBody TwoFactorCode body) {
        twoFactor.enable(me, body.code());
        return ResponseEntity.ok(ApiResponse.ok("İki mərhələli giriş açıldı", null));
    }

    @PostMapping("/2fa/disable")
    public ResponseEntity<ApiResponse<Void>> twoFactorDisable(@AuthenticationPrincipal StaffUser me,
                                                              @Valid @RequestBody TwoFactorDisable body) {
        twoFactor.disable(me, body.password(), body.code());
        return ResponseEntity.ok(ApiResponse.ok("İki mərhələli giriş söndürüldü", null));
    }

    /** Admin: telefonunu itirən işçinin 2FA-sını sıfırlayır (sessiyaları bağlanır). */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/users/{id}/2fa/reset")
    public ResponseEntity<ApiResponse<Void>> twoFactorReset(@PathVariable Long id) {
        twoFactor.adminReset(id);
        return ResponseEntity.ok(ApiResponse.ok("İki mərhələli giriş sıfırlandı", null));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/users")
    public ResponseEntity<ApiResponse<List<StaffDto>>> list(@RequestParam(required = false) StaffRole role,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "50") int size,
                                                            @RequestParam(required = false) String sort) {
        var req = PageRequestFactory.of(page, size, sort, Set.of("id", "fullName", "email", "role", "createdAt"), "id", Sort.Direction.ASC);
        Page<StaffDto> r = service.list(role, req);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/users")
    public ResponseEntity<ApiResponse<StaffDto>> create(@AuthenticationPrincipal StaffUser me,
                                                        @Valid @RequestBody StaffUpsertDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("Yaradıldı", service.create(me, dto)));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/users/{id}")
    public ResponseEntity<ApiResponse<StaffDto>> update(@AuthenticationPrincipal StaffUser me,
                                                        @PathVariable Long id, @Valid @RequestBody StaffUpsertDto dto) {
        return ResponseEntity.ok(ApiResponse.ok("Yeniləndi", service.update(me, id, dto)));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/users/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@AuthenticationPrincipal StaffUser me,
                                                    @PathVariable Long id) {
        service.delete(me, id);
        return ResponseEntity.ok(ApiResponse.ok("Silindi", null));
    }
}
