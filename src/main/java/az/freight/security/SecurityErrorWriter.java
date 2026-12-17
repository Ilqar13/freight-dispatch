package az.freight.security;

import az.freight.dto.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;

/** Təhlükəsizlik xətalarını API-nin adi formatında yazır: {"success":false,"message":"..."}. */
final class SecurityErrorWriter {

    private final ObjectMapper json;

    SecurityErrorWriter(ObjectMapper json) {
        this.json = json;
    }

    void write(HttpServletRequest request, HttpServletResponse response, int status, String message) throws IOException {
        if (response.isCommitted()) return;
        response.setStatus(status);
        if (isEventStream(request)) {
            return;   // SSE klienti (EventSource) JSON oxumur: yalnız status, gövdəsiz
        }
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ApiResponse.error(message));
    }

    static boolean isEventStream(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return (accept != null && accept.contains("text/event-stream")) || request.getRequestURI().endsWith("/stream");
    }
}
