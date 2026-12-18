package az.freight.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.dto.*;
import az.freight.entity.Customer;
import az.freight.mapper.CustomerMapper;
import az.freight.service.AssistantService;
import az.freight.service.IdempotentOrders;
import az.freight.service.assistant.live.LiveAssistantService;
import az.freight.service.assistant.live.LiveSessionDto;
import az.freight.service.assistant.live.LiveToolRequest;
import az.freight.service.assistant.live.LiveToolResultDto;
import az.freight.service.SpeechService;
import az.freight.service.VoiceService;
import az.freight.service.CustomerAuthService;
import az.freight.service.CustomerService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Müştəri portalı. Qeydiyyat və giriş istisna olmaqla hamısı X-Customer-Token tələb edir. */
@RestController
@PreAuthorize("hasRole('CUSTOMER')")
@RequestMapping("/api/customer")
@RequiredArgsConstructor
public class CustomerPortalController {

    private final CustomerAuthService auth;
    private final CustomerService service;
    private final CustomerMapper mapper;
    private final AssistantService assistant;
    private final SpeechService speech;
    private final VoiceService voice;
    private final az.freight.service.CustomerPasswordResetService passwordReset;
    private final LiveAssistantService live;
    private final IdempotentOrders idempotent;

    /** Parolu unutdum: e-poçta birdəfəlik link. Cavab həmişə eynidir (e-poçtun mövcudluğu bəlli olmur). */
    @PreAuthorize("permitAll()")
    @PostMapping("/password/forgot")
    public ResponseEntity<ApiResponse<Void>> forgotPassword(@Valid @RequestBody az.freight.dto.ForgotPasswordRequest req) {
        passwordReset.requestReset(req.email());
        return ResponseEntity.ok(ApiResponse.ok(az.freight.service.CustomerPasswordResetService.SENT, null));
    }

    /** Linkdəki token + yeni parol. Uğurlu olanda bütün sessiyalar bağlanır, yenidən daxil olmaq lazımdır. */
    @PreAuthorize("permitAll()")
    @PostMapping("/password/reset")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@Valid @RequestBody az.freight.dto.ResetPasswordRequest req) {
        passwordReset.reset(req.token(), req.password());
        return ResponseEntity.ok(ApiResponse.ok("Parol dəyişdirildi. Yeni parolla daxil olun.", null));
    }

    @PreAuthorize("permitAll()")
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<CustomerDto>> register(@Valid @RequestBody CustomerRegisterDto dto) {
        return ResponseEntity.ok(ApiResponse.ok(
                "Qeydiyyat qəbul olundu. Dispetçer təsdiq etdikdən sonra sifariş verə bilərsiniz",
                service.register(dto)));
    }

    @PreAuthorize("permitAll()")
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<CustomerLoginResponse>> login(@Valid @RequestBody CustomerLoginRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(auth.login(req)));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestHeader(AuthAttributes.CUSTOMER_HEADER) String token) {
        auth.logout(token);
        return ResponseEntity.ok(ApiResponse.ok("OK", null));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<CustomerDto>> me(@AuthenticationPrincipal Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(mapper.toDto(c)));
    }

    @PutMapping("/me")
    public ResponseEntity<ApiResponse<CustomerDto>> updateMe(
            @AuthenticationPrincipal Customer c, @Valid @RequestBody CustomerProfileDto dto) {
        return ResponseEntity.ok(ApiResponse.ok("Updated", service.updateProfile(c, dto)));
    }

    @GetMapping("/orders")
    public ResponseEntity<ApiResponse<List<OrderDto>>> orders(
            @AuthenticationPrincipal Customer c,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        Page<OrderDto> r = service.myOrders(c, page, size);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }

    /** {@code Idempotency-Key} başlığı (istəyə bağlı): eyni açarla təkrar sorğu yeni sifariş yaratmır. */
    @PostMapping("/orders")
    public ResponseEntity<ApiResponse<OrderDto>> create(
            @AuthenticationPrincipal Customer c, @Valid @RequestBody OrderDto dto,
            @RequestHeader(value = IdempotentOrders.HEADER, required = false) String idempotencyKey) {
        OrderDto created = idempotent.create("CUSTOMER:" + c.getId(), idempotencyKey,
                () -> service.createOrder(c, dto), id -> service.myOrder(c, id));
        return ResponseEntity.ok(ApiResponse.ok("Created", created));
    }

    @GetMapping("/orders/{id}")
    public ResponseEntity<ApiResponse<OrderDto>> order(
            @AuthenticationPrincipal Customer c, @PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.myOrder(c, id)));
    }

    @GetMapping("/orders/{id}/events")
    public ResponseEntity<ApiResponse<List<OrderEventDto>>> events(
            @AuthenticationPrincipal Customer c, @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Page<OrderEventDto> r = service.myOrderEvents(c, id, page, size);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }

    @PostMapping("/orders/{id}/cancel")
    public ResponseEntity<ApiResponse<OrderDto>> cancel(
            @AuthenticationPrincipal Customer c, @PathVariable Long id,
            @RequestBody(required = false) java.util.Map<String, String> body) {
        String reason = body == null ? null : body.get("reason");
        return ResponseEntity.ok(ApiResponse.ok("Cancelled", service.cancelOrder(c, id, reason)));
    }

    /** Müştəri köməkçisi (Claude): sərbəst mətnlə sifariş, status və ləğv. */
    @PostMapping("/assistant")
    public ResponseEntity<ApiResponse<AssistantResponse>> assistant(
            @AuthenticationPrincipal Customer c, @Valid @RequestBody AssistantRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(assistant.chat(c, req)));
    }

    /** Təsdiq gözləyən layihə (tətbiq yenidən açılanda kartı bərpa etmək üçün); yoxdursa data = null. */
    @GetMapping("/assistant/pending")
    public ResponseEntity<ApiResponse<az.freight.dto.PendingActionDto>> assistantPending(
            @AuthenticationPrincipal Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(assistant.pending(c)));
    }

    /** "Təsdiq et": müştəri ekranda gördüyü layihəni (sifariş və ya ləğv) icra edir. */
    @PostMapping("/assistant/actions/{id}/confirm")
    public ResponseEntity<ApiResponse<AssistantResponse>> confirmAction(
            @AuthenticationPrincipal Customer c, @PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.ok(assistant.confirm(c, id)));
    }

    /** "İmtina": layihə silinir. */
    @DeleteMapping("/assistant/actions/{id}")
    public ResponseEntity<ApiResponse<AssistantResponse>> dismissAction(
            @AuthenticationPrincipal Customer c, @PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.ok(assistant.dismiss(c, id)));
    }

    /** Serverdə səs tanıma (Whisper) və səsləndirmə (Azure) qoşuludurmu. */
    @GetMapping("/assistant/speech")
    public ResponseEntity<ApiResponse<Map<String, Object>>> speechStatus() {
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "enabled", speech.enabled(),
                "tts", voice.enabled(),
                "voice", voice.voice(),
                "live", live.enabled())));
    }

    /**
     * Canlı danışıq (Gemini Live): qısa ömürlü token. Tətbiq onunla birbaşa Gemini-yə WebSocket açır;
     * API açarı serverdən çıxmır. 503 — qoşulmayıb, 429 — saatlıq limit.
     */
    @PostMapping("/assistant/live/session")
    public ResponseEntity<ApiResponse<LiveSessionDto>> liveSession(@AuthenticationPrincipal Customer c) {
        return ResponseEntity.ok(ApiResponse.ok(live.openSession(c)));
    }

    /** Canlı danışıqda Gemini-nin istədiyi alət: nəticə tətbiq tərəfindən Gemini-yə toolResponse kimi qaytarılır. */
    @PostMapping("/assistant/live/tool")
    public ResponseEntity<ApiResponse<LiveToolResultDto>> liveTool(@AuthenticationPrincipal Customer c,
                                                                   @Valid @RequestBody LiveToolRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(live.runTool(c, req)));
    }

    /** Köməkçinin cavabını səsləndirir (Azure, Azərbaycan dili) → audio/mpeg. */
    @PostMapping(value = "/assistant/speak", produces = "audio/mpeg")
    public ResponseEntity<byte[]> speak(@AuthenticationPrincipal Customer c,
                                        @RequestBody Map<String, String> body) {
        byte[] mp3 = voice.speak("CUSTOMER:" + c.getId(), body == null ? null : body.get("text"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/mpeg"))
                .cacheControl(CacheControl.noStore())
                .body(mp3);
    }

    /** Səs → mətn (Whisper, Azərbaycan dili). Mətn köməkçiyə adi mesaj kimi göndərilir. */
    @PostMapping(value = "/assistant/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> transcribe(
            @AuthenticationPrincipal Customer c, @RequestParam("audio") MultipartFile audio) {
        return ResponseEntity.ok(ApiResponse.ok(Map.of("text", speech.transcribe("CUSTOMER:" + c.getId(), audio))));
    }
}
