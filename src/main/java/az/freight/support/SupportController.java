package az.freight.support;

import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import az.freight.entity.StaffUser;
import az.freight.media.MediaKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Canlı dəstək.
 * <pre>
 * Müştəri:  POST /api/customer/support, GET /current, GET /{id}, POST /{id}/seen|messages|images|videos|voices|close,
 *           GET /{id}/images|videos|voices/{mediaId}
 * İşçi:     GET /api/support, /summary, /operators; GET /{id}; POST /{id}/seen|accept|messages|images|videos|voices|close|price-decision;
 *           PUT /{id}/auto-close|price; POST /presence, /presence/leave; PUT /availability; PUT /operators/{staffId} (admin)
 * </pre>
 */
@RestController
public class SupportController {

    private static final String MULTIPART = MediaType.MULTIPART_FORM_DATA_VALUE;

    private final SupportService service;

    public SupportController(SupportService service) {
        this.service = service;
    }

    // ================================================================== müştəri

    public record OpenRequest(@NotBlank String topic, String stage, Long orderId, @Size(max = 4000) String summary) { }

    public record TextRequest(@NotBlank @Size(max = 2000) String text) { }

    public record CustomerSeen(long lastId, boolean active) { }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping("/api/customer/support")
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> open(@AuthenticationPrincipal Customer c,
                                                                         @Valid @RequestBody OpenRequest req) {
        return ok(service.open(c, req.topic(), req.stage(), req.orderId(), req.summary()));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/support/current")
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> current(@AuthenticationPrincipal Customer c) {
        return ok(service.current(c));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/support/{id}")
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> view(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ok(service.view(c, id));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping("/api/customer/support/{id}/seen")
    public ResponseEntity<ApiResponse<Void>> customerSeen(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                         @RequestBody CustomerSeen req) {
        service.customerSeen(c, id, req.lastId(), req.active());
        return ok(null);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping("/api/customer/support/{id}/messages")
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> customerText(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                                                 @Valid @RequestBody TextRequest req) {
        return ok(service.customerText(c, id, req.text()));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping(value = "/api/customer/support/{id}/images", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> customerImage(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                                                  @RequestPart("image") MultipartFile image,
                                                                                  @RequestParam(value = "text", required = false) String text) {
        return ok(service.customerFile(c, id, MediaKind.IMAGE, image, text));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping(value = "/api/customer/support/{id}/videos", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> customerVideo(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                                                  @RequestPart("video") MultipartFile video,
                                                                                  @RequestParam(value = "text", required = false) String text) {
        return ok(service.customerFile(c, id, MediaKind.VIDEO, video, text));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping(value = "/api/customer/support/{id}/voices", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> customerVoice(@AuthenticationPrincipal Customer c, @PathVariable long id,
                                                                                  @RequestPart("audio") MultipartFile audio) {
        return ok(service.customerVoice(c, id, audio));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @PostMapping("/api/customer/support/{id}/close")
    public ResponseEntity<ApiResponse<SupportService.CustomerTicket>> customerClose(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ok(service.customerClose(c, id));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/support/{id}/images/{mediaId}")
    public ResponseEntity<Resource> customerImageFile(@AuthenticationPrincipal Customer c, @PathVariable long id, @PathVariable long mediaId) {
        return service.customerMedia(c, id, mediaId, MediaKind.IMAGE);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/support/{id}/videos/{mediaId}")
    public ResponseEntity<Resource> customerVideoFile(@AuthenticationPrincipal Customer c, @PathVariable long id, @PathVariable long mediaId) {
        return service.customerMedia(c, id, mediaId, MediaKind.VIDEO);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/support/{id}/voices/{mediaId}")
    public ResponseEntity<Resource> customerVoiceFile(@AuthenticationPrincipal Customer c, @PathVariable long id, @PathVariable long mediaId) {
        return service.customerMedia(c, id, mediaId, MediaKind.VOICE);
    }

    // ================================================================== işçi

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support")
    public ResponseEntity<ApiResponse<List<SupportService.TicketRow>>> list(@AuthenticationPrincipal StaffUser me,
                                                                          @RequestParam(defaultValue = "false") boolean closed,
                                                                          @RequestParam(defaultValue = "0") int page,
                                                                          @RequestParam(defaultValue = "50") int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        SupportService.Page result = service.list(me, closed, p, s);
        return ResponseEntity.ok(ApiResponse.page(result.rows(), p, s, result.total()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/summary")
    public ResponseEntity<ApiResponse<SupportService.Summary>> summary(@AuthenticationPrincipal StaffUser me) {
        return ok(service.summary(me));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/presence")
    public ResponseEntity<ApiResponse<SupportService.Presence>> presence(@AuthenticationPrincipal StaffUser me) {
        return ok(service.presence(me));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/presence/leave")
    public ResponseEntity<ApiResponse<Void>> leave(@AuthenticationPrincipal StaffUser me) {
        service.leave(me);
        return ok(null);
    }

    public record AvailabilityRequest(boolean available) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PutMapping("/api/support/availability")
    public ResponseEntity<ApiResponse<SupportService.Presence>> availability(@AuthenticationPrincipal StaffUser me,
                                                                           @RequestBody AvailabilityRequest req) {
        return ok(service.availability(me, req.available()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/operators")
    public ResponseEntity<ApiResponse<List<SupportService.OperatorRow>>> operators() {
        return ok(service.operators());
    }

    public record OperatorRequest(boolean operator) { }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/api/support/operators/{staffId}")
    public ResponseEntity<ApiResponse<List<SupportService.OperatorRow>>> setOperator(@PathVariable long staffId,
                                                                                    @RequestBody OperatorRequest req) {
        return ok(service.setOperator(staffId, req.operator()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/{id}")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> staffView(@AuthenticationPrincipal StaffUser me, @PathVariable long id) {
        return ok(service.view(me, id));
    }

    public record StaffSeen(long lastId) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/{id}/seen")
    public ResponseEntity<ApiResponse<Void>> staffSeen(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                      @RequestBody StaffSeen req) {
        service.staffSeen(me, id, req.lastId());
        return ok(null);
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/{id}/accept")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> accept(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                        @RequestParam(defaultValue = "false") boolean takeover) {
        return ok(service.accept(me, id, takeover));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/{id}/messages")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> staffText(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                           @Valid @RequestBody TextRequest req) {
        return ok(service.staffText(me, id, req.text()));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping(value = "/api/support/{id}/images", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> staffImage(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                            @RequestPart("image") MultipartFile image,
                                                                            @RequestParam(value = "text", required = false) String text) {
        return ok(service.staffFile(me, id, MediaKind.IMAGE, image, text));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping(value = "/api/support/{id}/videos", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> staffVideo(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                            @RequestPart("video") MultipartFile video,
                                                                            @RequestParam(value = "text", required = false) String text) {
        return ok(service.staffFile(me, id, MediaKind.VIDEO, video, text));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping(value = "/api/support/{id}/voices", consumes = MULTIPART)
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> staffVoice(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                            @RequestPart("audio") MultipartFile audio) {
        return ok(service.staffVoice(me, id, audio));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/{id}/images/{mediaId}")
    public ResponseEntity<Resource> staffImageFile(@PathVariable long id, @PathVariable long mediaId) {
        return service.staffMedia(id, mediaId, MediaKind.IMAGE);
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/{id}/videos/{mediaId}")
    public ResponseEntity<Resource> staffVideoFile(@PathVariable long id, @PathVariable long mediaId) {
        return service.staffMedia(id, mediaId, MediaKind.VIDEO);
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/support/{id}/voices/{mediaId}")
    public ResponseEntity<Resource> staffVoiceFile(@PathVariable long id, @PathVariable long mediaId) {
        return service.staffMedia(id, mediaId, MediaKind.VOICE);
    }

    public record AutoCloseRequest(boolean enabled) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PutMapping("/api/support/{id}/auto-close")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> autoClose(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                           @RequestBody AutoCloseRequest req) {
        return ok(service.autoClose(me, id, req.enabled()));
    }

    public record CloseRequest(@Size(max = 500) String resolution) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/{id}/close")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> close(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                       @Valid @RequestBody CloseRequest req) {
        return ok(service.staffClose(me, id, req.resolution()));
    }

    public record PriceRequest(@NotNull @Positive Double price) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PutMapping("/api/support/{id}/price")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> price(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                       @Valid @RequestBody PriceRequest req) {
        return ok(service.setPrice(me, id, req.price()));
    }

    public record PriceDecision(@NotBlank String action, Double price) { }

    @PreAuthorize("hasRole('DISPATCHER')")
    @PostMapping("/api/support/{id}/price-decision")
    public ResponseEntity<ApiResponse<SupportService.StaffTicket>> priceDecision(@AuthenticationPrincipal StaffUser me, @PathVariable long id,
                                                                               @Valid @RequestBody PriceDecision req) {
        return ok(service.priceDecision(me, id, req.action(), req.price()));
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data) {
        return ResponseEntity.ok(ApiResponse.ok(data));
    }
}
