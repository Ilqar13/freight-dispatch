package az.freight.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Actuator metrikləri üçün "Authorization: Bearer METRICS_TOKEN" (Prometheus scrape). Token sabit vaxtda müqayisə
 * olunur. Token təyin olunmayıbsa: dev-də açıq (ROLE_METRICS verilir), prod-da 404 — metriklər səhvən internetə
 * açılmasın. /actuator/health və /info bu filtrə baxmadan açıqdır (Docker HEALTHCHECK).
 */
public class MetricsTokenFilter extends OncePerRequestFilter {

    static final String ROLE = "ROLE_METRICS";

    private final byte[] token;
    private final boolean prod;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public MetricsTokenFilter(String token, boolean prod) {
        this.token = token == null || token.isBlank() ? null : token.trim().getBytes(StandardCharsets.UTF_8);
        this.prod = prod;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/") || path.equals("/actuator/info");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (token == null) {
            if (prod) {
                res.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            grant();
        } else {
            String h = req.getHeader("Authorization");
            byte[] given = h != null && h.startsWith("Bearer ")
                    ? h.substring(7).trim().getBytes(StandardCharsets.UTF_8) : new byte[0];
            if (MessageDigest.isEqual(token, given)) grant();
        }
        chain.doFilter(req, res);
    }

    private void grant() {
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "prometheus", null, List.of(new SimpleGrantedAuthority(ROLE))));
        contextHolder.setContext(context);
    }
}
