package az.freight.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import az.freight.security.AuthAttributes;
import az.freight.dto.ApiResponse;
import az.freight.dto.SiteContentDto;
import az.freight.service.SiteContentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Müştəri saytının məzmunu: GET hamı üçün (girişsiz), PUT redaktor/admin. */
@RestController
@RequestMapping("/api/site")
@RequiredArgsConstructor
public class SiteController {

    private final SiteContentService service;

    @GetMapping
    public ResponseEntity<ApiResponse<SiteContentDto>> get() {
        return ResponseEntity.ok(ApiResponse.ok(service.get()));
    }

    @PreAuthorize("hasRole('EDITOR')")
    @PutMapping
    public ResponseEntity<ApiResponse<SiteContentDto>> save(@RequestAttribute(AuthAttributes.ACTOR) String actor,
                                                            @Valid @RequestBody SiteContentDto dto) {
        return ResponseEntity.ok(ApiResponse.ok("Yadda saxlanıldı", service.save(dto, actor)));
    }
}
