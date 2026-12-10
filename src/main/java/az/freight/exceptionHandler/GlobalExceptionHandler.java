package az.freight.exceptionHandler;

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
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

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

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("The page you requested could not be found."));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadJson(HttpMessageNotReadableException ex) {
        log.warn("Bad JSON: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error("Invalid JSON"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("Invalid value for parameter: " + ex.getName()));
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
                .body(ApiResponse.error("Qeyd başqa sorğu tərəfindən dəyişdirilib, yenidən cəhd edin"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleIntegrity(DataIntegrityViolationException ex) {
        String msg = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage();
        String lower = msg == null ? "" : msg.toLowerCase();
        if (lower.contains("duplicate") || lower.contains("unique")) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error("Duplicate value"));
        }
        log.warn("Integrity violation: {}", msg);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error("Data integrity violation"));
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
        return ResponseEntity.internalServerError().body(ApiResponse.error("Internal error"));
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
