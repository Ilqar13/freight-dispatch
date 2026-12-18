package az.freight.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import az.freight.entity.StaffUser;
import az.freight.service.IdempotentOrders;
import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import az.freight.dto.ApiResponse;
import az.freight.dto.OrderDto;
import az.freight.dto.OrderStatusUpdateDto;
import az.freight.factory.PageRequestFactory;
import az.freight.dto.OrderEventDto;
import az.freight.service.OrderEventService;
import az.freight.service.OrderService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@PreAuthorize("hasRole('DISPATCHER')")
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService service;
    private final OrderEventService eventService;
    private final IdempotentOrders idempotent;

    @GetMapping
    public ResponseEntity<ApiResponse<List<OrderDto>>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String sort) {
        var req = PageRequestFactory.of(
                page, size, sort,
                Set.of("id", "createdAt", "tons", "status"),
                "createdAt", Sort.Direction.DESC);
        Page<OrderDto> result = service.list(req);
        return ResponseEntity.ok(ApiResponse.page(result.getContent(), result.getNumber(), result.getSize(), result.getTotalElements()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<OrderDto>> getById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.get(id)));
    }

    /** {@code Idempotency-Key} başlığı (istəyə bağlı): eyni açarla təkrar sorğu yeni sifariş yaratmır. */
    @PostMapping
    public ResponseEntity<ApiResponse<OrderDto>> create(@AuthenticationPrincipal StaffUser me, @Valid @RequestBody OrderDto dto,
                                                        @RequestHeader(value = IdempotentOrders.HEADER, required = false) String idempotencyKey) {
        OrderDto created = idempotent.create("STAFF:" + me.getId(), idempotencyKey, () -> service.create(dto), service::get);
        return ResponseEntity.ok(ApiResponse.ok("Created", created));
    }

    /** Sürücü "yola çıxdı / çatdırdı" edir və ya sifarişi ləğv edir/hovuza qaytarır. */
    @PutMapping("/{id}/status")
    public ResponseEntity<ApiResponse<OrderDto>> updateStatus(@PathVariable Long id,
                                                              @Valid @RequestBody OrderStatusUpdateDto dto,
                                                              @RequestAttribute(name = AuthAttributes.ACTOR, required = false) String user) {
        return ResponseEntity.ok(ApiResponse.ok("Updated", service.updateStatus(id, dto, user)));
    }

    /** Sifarişin tarixçəsi (ən yenisi əvvəldə), səhifə-səhifə. */
    @GetMapping("/{id}/events")
    public ResponseEntity<ApiResponse<List<OrderEventDto>>> events(@PathVariable Long id,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "50") int size) {
        service.get(id);
        Page<OrderEventDto> r = eventService.page(id, page, size);
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }
}
