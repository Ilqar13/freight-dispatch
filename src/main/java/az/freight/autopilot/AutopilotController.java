package az.freight.autopilot;

import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.dto.ApiResponse;
import az.freight.entity.StaffUser;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Avtopilot (dispetçer tətbiqi). Baxmaq: SUPER_ADMIN, ADMIN, DISPATCHER. Dəyişmək: yalnız SUPER_ADMIN, ADMIN.
 * <pre>
 *  GET  /api/autopilot                          ayarlar + son 24 saatın statistikası
 *  PUT  /api/autopilot                          { settings: {...}, includePending }
 *  POST /api/autopilot/run                      indi yoxla (gözləyən sifarişlər, vaxtı keçmiş təsdiqlər)
 *  GET  /api/autopilot/decisions?orderId=&limit= qərarlar tarixçəsi
 *  PUT  /api/order/{id}/manual                  { manualOnly } — avtopilot bu sifarişə toxunmasın
 * </pre>
 */
@RestController
@PreAuthorize("hasRole('DISPATCHER')")
@RequiredArgsConstructor
public class AutopilotController {

    private final AutopilotAdminService admin;
    private final AutopilotKick kick;

    @GetMapping("/api/autopilot")
    public ResponseEntity<ApiResponse<AutopilotDtos.Overview>> get(@AuthenticationPrincipal StaffUser me) {
        return ResponseEntity.ok(ApiResponse.ok(admin.overview(me)));
    }

    @PutMapping("/api/autopilot")
    public ResponseEntity<ApiResponse<AutopilotDtos.Overview>> update(@AuthenticationPrincipal StaffUser me,
                                                                     @RequestAttribute(AuthAttributes.ACTOR) String actor,
                                                                     @Valid @RequestBody AutopilotDtos.UpdateRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(admin.update(req, me, actor)));
    }

    @PostMapping("/api/autopilot/run")
    public ResponseEntity<ApiResponse<Void>> run() {
        kick.later();
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @GetMapping("/api/autopilot/decisions")
    public ResponseEntity<ApiResponse<List<AutopilotStore.Decision>>> decisions(@RequestParam(required = false) Long orderId,
                                                                               @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(ApiResponse.ok(admin.decisions(orderId, limit)));
    }

    @PutMapping("/api/order/{id}/manual")
    public ResponseEntity<ApiResponse<Void>> manual(@PathVariable long id,
                                                    @RequestAttribute(AuthAttributes.ACTOR) String actor,
                                                    @RequestBody AutopilotDtos.ManualRequest req) {
        admin.manual(id, req.manualOnly(), actor);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
