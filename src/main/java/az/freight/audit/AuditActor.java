package az.freight.audit;

import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.StaffUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;

/** Dəyişikliyi kim etdi: SecurityContext-dəki hesab; yoxdursa sistem (avtopilot, planlı iş). */
public record AuditActor(String type, String name) {

    public static final AuditActor SYSTEM = new AuditActor("SYSTEM", "Sistem (avtopilot / planlı iş)");
    public static final AuditActor PUBLIC = new AuditActor("PUBLIC", "Girişsiz sorğu (qeydiyyat, parol bərpası)");

    public static AuditActor current() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        Object p = a == null || !a.isAuthenticated() ? null : a.getPrincipal();
        if (p instanceof StaffUser u) return new AuditActor("STAFF", u.getFullName() + " <" + u.getEmail() + ">");
        if (p instanceof Customer c) return new AuditActor("CUSTOMER", "Müştəri: " + c.getName() + " <" + c.getEmail() + ">");
        if (p instanceof Driver d) return new AuditActor("DRIVER", "Sürücü: " + d.getFullName() + " (#" + d.getId() + ")");
        // Girişsiz veb sorğu (qeydiyyat, parol bərpası) — sistem deyil
        if (RequestContextHolder.getRequestAttributes() != null) return PUBLIC;
        return SYSTEM;
    }
}
