package az.freight.proof;

import az.freight.dto.ApiResponse;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Təhvil sübutu: sürücü şəkil və imza əlavə edir, müştəri (öz sifarişi) və dispetçer baxır.
 * Fayllar tokenlə qorunur: brauzer {@code <img src>} yox, sorğu ilə yükləyir.
 */
@RestController
public class ProofController {

    private final ProofService service;

    public ProofController(ProofService service) {
        this.service = service;
    }

    // ------------------------------------------------------------ sürücü

    @PreAuthorize("hasRole('DRIVER')")
    @GetMapping("/api/driver/orders/{id}/proof")
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> driverProof(@AuthenticationPrincipal Driver d, @PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.forDriver(d, id)));
    }

    @PreAuthorize("hasRole('DRIVER')")
    @PostMapping(value = "/api/driver/orders/{id}/proof/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> addPhoto(@AuthenticationPrincipal Driver d, @PathVariable long id,
                                                                      @RequestParam("stage") String stage,
                                                                      @RequestPart("image") MultipartFile image) {
        return ResponseEntity.ok(ApiResponse.ok(service.addPhoto(d, id, stage, image)));
    }

    @PreAuthorize("hasRole('DRIVER')")
    @DeleteMapping("/api/driver/orders/{id}/proof/photos/{pid}")
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> deletePhoto(@AuthenticationPrincipal Driver d, @PathVariable long id,
                                                                         @PathVariable long pid) {
        return ResponseEntity.ok(ApiResponse.ok(service.deletePhoto(d, id, pid)));
    }

    @PreAuthorize("hasRole('DRIVER')")
    @PostMapping(value = "/api/driver/orders/{id}/proof/signature", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> sign(@AuthenticationPrincipal Driver d, @PathVariable long id,
                                                                  @RequestParam("receiverName") String receiverName,
                                                                  @RequestPart(value = "image", required = false) MultipartFile image,
                                                                  @RequestParam(value = "refusalReason", required = false) String refusalReason,
                                                                  @RequestParam(value = "remark", required = false) String remark) {
        return ResponseEntity.ok(ApiResponse.ok(service.sign(d, id, receiverName, image, refusalReason, remark)));
    }

    @PreAuthorize("hasRole('DRIVER')")
    @GetMapping("/api/driver/orders/{id}/proof/photos/{pid}")
    public ResponseEntity<Resource> driverPhoto(@AuthenticationPrincipal Driver d, @PathVariable long id, @PathVariable long pid) {
        return service.photoForDriver(d, id, pid);
    }

    @PreAuthorize("hasRole('DRIVER')")
    @GetMapping("/api/driver/orders/{id}/proof/signature")
    public ResponseEntity<Resource> driverSignature(@AuthenticationPrincipal Driver d, @PathVariable long id) {
        return service.signatureForDriver(d, id);
    }

    // ------------------------------------------------------------ müştəri

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/orders/{id}/proof")
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> customerProof(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.forCustomer(c, id)));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/orders/{id}/proof/photos/{pid}")
    public ResponseEntity<Resource> customerPhoto(@AuthenticationPrincipal Customer c, @PathVariable long id, @PathVariable long pid) {
        return service.photoForCustomer(c, id, pid);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @GetMapping("/api/customer/orders/{id}/proof/signature")
    public ResponseEntity<Resource> customerSignature(@AuthenticationPrincipal Customer c, @PathVariable long id) {
        return service.signatureForCustomer(c, id);
    }

    // ------------------------------------------------------------ dispetçer

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/order/{id}/proof")
    public ResponseEntity<ApiResponse<ProofService.ProofDto>> staffProof(@PathVariable long id) {
        return ResponseEntity.ok(ApiResponse.ok(service.forStaff(id)));
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/order/{id}/proof/photos/{pid}")
    public ResponseEntity<Resource> staffPhoto(@PathVariable long id, @PathVariable long pid) {
        return service.photoForStaff(id, pid);
    }

    @PreAuthorize("hasRole('DISPATCHER')")
    @GetMapping("/api/order/{id}/proof/signature")
    public ResponseEntity<Resource> staffSignature(@PathVariable long id) {
        return service.signatureForStaff(id);
    }
}
