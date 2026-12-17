package az.freight.exceptionHandler;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import az.freight.dto.ApiResponse;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    /** Unikal sahə təkrarlananda (nömrə, VIN, e-poçt, FİN...). Frontend bu mətnə görə xüsusi mesaj göstərə bilər. */
    public static final String DUPLICATE = "Bu dəyər artıq mövcuddur";

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleResourceNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApi(ApiException ex, HttpServletRequest request) {
        if (isEventStream(request)) {
            // SSE (text/event-stream) sorğusuna JSON yazmaq olmur: yalnız status (401/403/...), gövdəsiz
            return ResponseEntity.status(ex.status()).build();
        }
        return ResponseEntity.status(ex.status()).body(ApiResponse.error(ex.getMessage()));
    }

    /** @PreAuthorize rəddi controller daxilində baş verir — ümumi 500 handler-inə düşməsin. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleDenied(AccessDeniedException ex, HttpServletRequest request) {
        if (isEventStream(request)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Bu bölməyə icazəniz yoxdur"));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthenticated(AuthenticationException ex, HttpServletRequest request) {
        if (isEventStream(request)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("Giriş tələb olunur"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("Belə ünvan yoxdur"));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleTooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.error("Fayl çox böyükdür"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadJson(HttpMessageNotReadableException ex) {
        log.warn("Bad JSON: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error("Sorğunun JSON formatı səhvdir"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("Parametrin dəyəri yanlışdır: " + ex.getName()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(msg));
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiResponse<Void>> handleOptimisticLock(ObjectOptimisticLockingFailureException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error(az.freight.service.Versions.STALE));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleIntegrity(DataIntegrityViolationException ex) {
        String msg = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage();
        String lower = msg == null ? "" : msg.toLowerCase();
        if (lower.contains("duplicate") || lower.contains("unique")) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(DUPLICATE));
        }
        log.warn("Integrity violation: {}", msg);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error("Məlumat bazanın qaydalarına uyğun deyil (əlaqəli qeyd və ya məcburi sahə)"));
    }

    /** Məs. brauzerdə POST endpointini açmaq (GET): 500 yox, 405. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.error("Bu ünvan " + ex.getMethod() + " metodunu qəbul etmir"
                        + (ex.getSupportedHttpMethods() == null ? "" : " (gözlənilən: " + ex.getSupportedHttpMethods() + ")")));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiResponse.error("Content-Type dəstəklənmir: " + ex.getContentType() + " (application/json göndərin)"));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    public ResponseEntity<ApiResponse<Void>> handleMissing(Exception ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error("Sorğuda lazım olan sahə yoxdur: " + ex.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAll(Exception ex, HttpServletResponse response) {
        // Brauzer bağlantını özü bağlayıb (tab bağlandı, səhifə yeniləndi, telefon yuxuya getdi) —
        // xəta deyil və cavab yazmağa yer yoxdur. Xüsusən canlı bildiriş axınında (SSE) tez-tez olur.
        if (clientGone(ex) || isEventStream(response)) {
            log.debug("Müştəri bağlantını bağladı: {}", ex.toString());
            return null;   // heç nə yazılmır
        }
        log.error("Unhandled exception", ex);
        return ResponseEntity.internalServerError().body(ApiResponse.error("Serverdə gözlənilməz xəta baş verdi, bir az sonra yenidən cəhd edin"));
    }

    /** Səbəblər zəncirində "bağlantı qırıldı" tipli xəta varmı (Windows, Linux, Tomcat, Spring adları). */
    static boolean clientGone(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            String cls = t.getClass().getSimpleName();
            if (cls.equals("ClientAbortException") || cls.equals("AsyncRequestNotUsableException")) return true;
            if (t instanceof IOException) {
                String msg = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
                if (msg.contains("broken pipe") || msg.contains("connection reset")
                        || msg.contains("connection was aborted") || msg.contains("forcibly closed")) {
                    return true;
                }
            }
            if (t.getCause() == t) break;
        }
        return false;
    }

    private static boolean isEventStream(HttpServletResponse response) {
        String type = response == null ? null : response.getContentType();
        return type != null && type.startsWith("text/event-stream");
    }

    private static boolean isEventStream(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return (accept != null && accept.contains("text/event-stream"))
                || request.getRequestURI().endsWith("/stream");
    }
}
