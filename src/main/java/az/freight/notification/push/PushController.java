package az.freight.notification.push;

import az.freight.config.CustomerAuthInterceptor;
import az.freight.config.DriverAuthInterceptor;
import az.freight.config.StaffAuthInterceptor;
import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.StaffUser;
import az.freight.notification.RecipientType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Telefon/brauzer push bildirişləri (Firebase):
 * <pre>
 *  GET  /api/{staff|customer|driver}/push/config        push aktivdirmi + Firebase veb konfiqurasiyası
 *  POST   /api/{staff|customer|driver}/push/token       { token, platform?, deviceId? } — bu cihazı qeyd et / yenilə
 *  DELETE /api/{staff|customer|driver}/push/token       { token } — çıxışda (mobil)
 *  POST   /api/{staff|customer|driver}/push/unregister  { token } — eyni, veb üçün (bəzi proksilər DELETE gövdəsini atır)
 * </pre>
 */
@RestController
@RequiredArgsConstructor
public class PushController {

    private final PushService push;

    /**
     * token — FCM registration token. platform — WEB | ANDROID | IOS (boş = WEB).
     * deviceId — cihazın sabit identifikatoru (mobil üçün tövsiyə olunur): token yenilənəndə köhnəsi avtomatik silinir.
     */
    public record TokenRequest(@NotBlank @Size(max = 512) String token, String platform, @Size(max = 200) String deviceId) {}

    /** Silmə üçün yalnız token lazımdır. */
    public record TokenOnly(@NotBlank @Size(max = 512) String token) {}

    // ------------------------------------------------------------ dispetçer
    @GetMapping("/api/staff/push/config")
    public ResponseEntity<ApiResponse<PushConfigDto>> staffConfig(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(push.config(RecipientType.STAFF, me.getId())));
    }

    @PostMapping("/api/staff/push/token")
    public ResponseEntity<ApiResponse<Void>> staffToken(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                        @Valid @RequestBody TokenRequest req,
                                                        @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        push.register(RecipientType.STAFF, me.getId(), req.token(), req.platform(), req.deviceId(), ua);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @PostMapping("/api/staff/push/unregister")
    public ResponseEntity<ApiResponse<Void>> staffUnregister(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                             @Valid @RequestBody TokenOnly req) {
        push.unregister(RecipientType.STAFF, me.getId(), req.token());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    // ------------------------------------------------------------ müştəri
    @GetMapping("/api/customer/push/config")
    public ResponseEntity<ApiResponse<PushConfigDto>> customerConfig(@RequestAttribute(CustomerAuthInterceptor.ATTR) Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(push.config(RecipientType.CUSTOMER, c.getId())));
    }

    @PostMapping("/api/customer/push/token")
    public ResponseEntity<ApiResponse<Void>> customerToken(@RequestAttribute(CustomerAuthInterceptor.ATTR) Customer c,
                                                           @Valid @RequestBody TokenRequest req,
                                                           @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        push.register(RecipientType.CUSTOMER, c.getId(), req.token(), req.platform(), req.deviceId(), ua);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @PostMapping("/api/customer/push/unregister")
    public ResponseEntity<ApiResponse<Void>> customerUnregister(@RequestAttribute(CustomerAuthInterceptor.ATTR) Customer c,
                                                                @Valid @RequestBody TokenOnly req) {
        push.unregister(RecipientType.CUSTOMER, c.getId(), req.token());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    // ------------------------------------------------------------ sürücü
    @GetMapping("/api/driver/push/config")
    public ResponseEntity<ApiResponse<PushConfigDto>> driverConfig(@RequestAttribute(DriverAuthInterceptor.ATTR) Driver d) {
        return ResponseEntity.ok(ApiResponse.ok(push.config(RecipientType.DRIVER, d.getId())));
    }

    @PostMapping("/api/driver/push/token")
    public ResponseEntity<ApiResponse<Void>> driverToken(@RequestAttribute(DriverAuthInterceptor.ATTR) Driver d,
                                                         @Valid @RequestBody TokenRequest req,
                                                         @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        push.register(RecipientType.DRIVER, d.getId(), req.token(), req.platform(), req.deviceId(), ua);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @PostMapping("/api/driver/push/unregister")
    public ResponseEntity<ApiResponse<Void>> driverUnregister(@RequestAttribute(DriverAuthInterceptor.ATTR) Driver d,
                                                              @Valid @RequestBody TokenOnly req) {
        push.unregister(RecipientType.DRIVER, d.getId(), req.token());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    // ------------------------------------------------------------ DELETE (mobil klientlər üçün eyni əməliyyat)
    @DeleteMapping("/api/staff/push/token")
    public ResponseEntity<ApiResponse<Void>> staffDelete(@RequestAttribute(StaffAuthInterceptor.ATTR) StaffUser me,
                                                         @Valid @RequestBody TokenOnly req) {
        return staffUnregister(me, req);
    }

    @DeleteMapping("/api/customer/push/token")
    public ResponseEntity<ApiResponse<Void>> customerDelete(@RequestAttribute(CustomerAuthInterceptor.ATTR) Customer c,
                                                            @Valid @RequestBody TokenOnly req) {
        return customerUnregister(c, req);
    }

    @DeleteMapping("/api/driver/push/token")
    public ResponseEntity<ApiResponse<Void>> driverDelete(@RequestAttribute(DriverAuthInterceptor.ATTR) Driver d,
                                                          @Valid @RequestBody TokenOnly req) {
        return driverUnregister(d, req);
    }
}
