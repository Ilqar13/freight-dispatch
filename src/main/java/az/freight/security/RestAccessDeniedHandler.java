package az.freight.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

/** 403: giriş edilib, amma rol bu bölməyə çatmır. */
final class RestAccessDeniedHandler implements AccessDeniedHandler {

    static final String MESSAGE = "Bu bölməyə icazəniz yoxdur";

    private final SecurityErrorWriter writer;

    RestAccessDeniedHandler(SecurityErrorWriter writer) {
        this.writer = writer;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex) throws IOException {
        writer.write(request, response, HttpServletResponse.SC_FORBIDDEN, MESSAGE);
    }
}
