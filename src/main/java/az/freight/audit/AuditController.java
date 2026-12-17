package az.freight.audit;

import az.freight.dto.ApiResponse;
import az.freight.factory.PageRequestFactory;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Audit jurnalı: yalnız ADMIN və SUPER_ADMIN (SecurityConfig + @PreAuthorize). */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/audit")
@RequiredArgsConstructor
public class AuditController {

    private final AuditLog audit;

    @GetMapping
    public ResponseEntity<ApiResponse<List<AuditEntryDto>>> list(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) Long entityId,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Page<AuditEntryDto> r = audit.search(entityType, entityId, actor, action, from, to, PageRequestFactory.of(page, size));
        return ResponseEntity.ok(ApiResponse.page(r.getContent(), r.getNumber(), r.getSize(), r.getTotalElements()));
    }
}
