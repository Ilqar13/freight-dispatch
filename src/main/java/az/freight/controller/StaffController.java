package az.freight.controller;

import az.freight.config.StaffAuthInterceptor;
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
@RequestMapping("/api/staff")
@RequiredArgsConstructor
public class StaffController {

    private final StaffAuthService auth;
    private final StaffService service;

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<StaffLoginResponse>> login(@Valid @RequestBody StaffLoginRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(auth.login(req)));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestHeader(value = StaffAuthInterceptor.HEADER, required = false) String token) {
        auth.logout(token);
        return ResponseEntity.ok(ApiResponse.ok("Çıxış edildi", null));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<StaffDto>> me(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(StaffAuthService.toDto(me)));
    }

    @PutMapping("/password")
    public ResponseEntity<ApiResponse<Void>> changePassword(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                            @RequestHeader(StaffAuthInterceptor.HEADER) String token,
                                                            @Valid @RequestBody ChangePasswordDto dto) {
        auth.changePassword(me, dto, token);
        return ResponseEntity.ok(ApiResponse.ok("Parol dəyişdirildi", null));
    }

    @GetMapping("/users")
    public ResponseEntity<ApiResponse<List<StaffDto>>> list(@RequestParam(required = false) StaffRole role,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "50") int size,
                                                            @RequestParam(required = false) String sort) {
        var req = PageRequestFactory.of(page, size, sort, Set.of("id", "fullName", "email", "role", "createdAt"), "id", Sort.Direction.ASC);
        Page<StaffDto> r = service.list(role, req);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }

    @PostMapping("/users")
    public ResponseEntity<ApiResponse<StaffDto>> create(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                        @Valid @RequestBody StaffUpsertDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("Yaradıldı", service.create(me, dto)));
    }

    @PutMapping("/users/{id}")
    public ResponseEntity<ApiResponse<StaffDto>> update(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                        @PathVariable Long id, @Valid @RequestBody StaffUpsertDto dto) {
        return ResponseEntity.ok(ApiResponse.ok("Yeniləndi", service.update(me, id, dto)));
    }

    @DeleteMapping("/users/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                    @PathVariable Long id) {
        service.delete(me, id);
        return ResponseEntity.ok(ApiResponse.ok("Silindi", null));
    }
}
