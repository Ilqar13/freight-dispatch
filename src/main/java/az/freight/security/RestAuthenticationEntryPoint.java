package az.freight.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/** 401: token yoxdur və ya etibarsızdır. Etibarsızdırsa mesaj səbəbi deyir (vaxtı bitib, hesab bloklanıb...). */
final class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    static final String DEFAULT_MESSAGE = "Giriş tələb olunur";

    private final SecurityErrorWriter writer;

    RestAuthenticationEntryPoint(SecurityErrorWriter writer) {
        this.writer = writer;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        Object failure = request.getAttribute(AuthAttributes.FAILURE);
        String message = failure instanceof AuthenticationException f && f.getMessage() != null
                ? f.getMessage() : DEFAULT_MESSAGE;
        writer.write(request, response, HttpServletResponse.SC_UNAUTHORIZED, message);
    }
}
