package az.freight.security;

import az.freight.entity.StaffUser;
import az.freight.util.ClientIp;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bir realmın başlığındakı opaque tokeni oxuyur və {@link AuthenticationManager}-ə verir.
 *
 * <ul>
 *   <li>Başlıq yoxdursa — anonim davam edir; qorunan ünvanda AuthorizationFilter → 401.</li>
 *   <li>Token etibarsızdırsa — səbəb yadda saxlanır və anonim davam edir: açıq ünvanlar (giriş, sayt məzmunu)
 *       köhnə tokenlə də işləyir, qorunanlarda 401 səbəbin mətni ilə qayıdır ("Sessiyanın vaxtı bitib" və s.).</li>
 *   <li>Uğurlu olanda kontekst request atributunda da saxlanır: SSE-nin ASYNC dispatch-ı onu görür.</li>
 * </ul>
 *
 * Bean deyil (@Component yoxdur): Spring Boot onu bütün sorğulara tətbiq olunan servlet filtri kimi qeydə almasın;
 * hər zəncir öz nüsxəsini yaradır.
 */
public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private final Realm realm;
    private final AuthenticationManager authenticationManager;
    private final Set<String> trustedProxies;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();
    private final SecurityContextRepository contextRepository = new RequestAttributeSecurityContextRepository();

    public TokenAuthenticationFilter(Realm realm, AuthenticationManager authenticationManager, Set<String> trustedProxies) {
        this.realm = realm;
        this.authenticationManager = authenticationManager;
        this.trustedProxies = trustedProxies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = request.getHeader(realm.header());
        if (token == null || token.isBlank()) {
            chain.doFilter(request, response);
            return;
        }
        TokenAuthentication attempt = TokenAuthentication.unauthenticated(realm, token.trim());
        attempt.setDetails(new RequestDetails(ClientIp.of(request, trustedProxies), request.getMethod(), request.getRequestURI()));
        try {
            Authentication result = authenticationManager.authenticate(attempt);
            SecurityContext context = contextHolder.createEmptyContext();
            context.setAuthentication(result);
            contextHolder.setContext(context);
            contextRepository.saveContext(context, request, response);
            if (result.getPrincipal() instanceof StaffUser u) {
                request.setAttribute(AuthAttributes.ACTOR, AccountNames.actor(u));
            }
        } catch (AuthenticationException e) {
            contextHolder.clearContext();
            request.setAttribute(AuthAttributes.FAILURE, e);
        }
        chain.doFilter(request, response);
    }
}
