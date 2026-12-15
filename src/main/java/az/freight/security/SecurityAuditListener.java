package az.freight.security;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Təhlükəsizlik auditi: etibarsız token və icazəsiz giriş cəhdləri ayrıca logger-ə ("security.audit") yazılır
 * və Prometheus-da sayılır: {@code freight_security_events_total{type, realm}}. Token və parol heç vaxt yazılmır.
 * Qrafanada ani artım — token oğurluğu/brute-force siqnalı.
 */
@Component
public class SecurityAuditListener {

    private static final Logger audit = LoggerFactory.getLogger("security.audit");

    private final MeterRegistry meters;

    public SecurityAuditListener(MeterRegistry meters) {
        this.meters = meters;
    }

    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        Authentication attempt = event.getAuthentication();
        String realm = attempt instanceof TokenAuthentication t ? t.realm().name() : "OTHER";
        String where = attempt.getDetails() instanceof RequestDetails d ? d.method() + " " + d.path() + " ip=" + d.ip() : "?";
        audit.warn("AUTH_FAILED realm={} {} reason={}", realm, where, event.getException().getMessage());
        count("auth_failed", realm);
    }

    @EventListener
    public void onAccessDenied(AuthorizationDeniedEvent<?> event) {
        Authentication who = event.getAuthentication().get();
        if (who == null || !who.isAuthenticated() || !(who instanceof TokenAuthentication t)) {
            return;   // anonim — 401 gedir, bu "token yoxdur" halıdır, audit üçün səs-küydür
        }
        String where = event.getSource() instanceof HttpServletRequest r ? r.getMethod() + " " + r.getRequestURI() : String.valueOf(event.getSource());
        audit.warn("ACCESS_DENIED realm={} user={} authorities={} {}", t.realm(), t.getName(), t.getAuthorities(), where);
        count("access_denied", t.realm().name());
    }

    private void count(String type, String realm) {
        Counter.builder("freight.security.events")
                .description("Etibarsız token və icazəsiz giriş cəhdləri")
                .tag("type", type).tag("realm", realm)
                .register(meters).increment();
    }
}
