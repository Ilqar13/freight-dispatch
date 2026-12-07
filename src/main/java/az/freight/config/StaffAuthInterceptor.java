package az.freight.config;

import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import az.freight.exception.ApiException;
import az.freight.service.StaffAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Dispetçer tətbiqinin API-si üçün X-Staff-Token yoxlaması və rol icazələri.
 * Sürücü (/api/driver/**) və müştəri (/api/customer/**) portalları öz interceptor-ları ilə qorunur.
 *
 * <pre>
 *  /api/staff/me, /logout, /password   → istənilən aktiv işçi
 *  /api/staff/users/**                  → SUPER_ADMIN, ADMIN (kimi idarə edə biləcəyini StaffService yoxlayır)
 *  PUT /api/site                         → SUPER_ADMIN, ADMIN, EDITOR
 *  qalan /api/**                         → SUPER_ADMIN, ADMIN, DISPATCHER
 * </pre>
 */
@Component
@RequiredArgsConstructor
public class StaffAuthInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Staff-Token";
    public static final String ATTR = "authStaff";
    /** Tarixçədə "kim etdi" kimi yazılan ad (əvvəlki X-User başlığının yerinə). */
    public static final String ACTOR = "staffActor";

    private static final Set<StaffRole> ADMINS = EnumSet.of(StaffRole.SUPER_ADMIN, StaffRole.ADMIN);
    private static final Set<StaffRole> SITE = EnumSet.of(StaffRole.SUPER_ADMIN, StaffRole.ADMIN, StaffRole.EDITOR);
    private static final Set<StaffRole> OPERATIONS = EnumSet.of(StaffRole.SUPER_ADMIN, StaffRole.ADMIN, StaffRole.DISPATCHER);

    private final StaffAuthService auth;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals("/api/site") && HttpMethod.GET.matches(request.getMethod())) {
            return true; // saytın məzmunu hamı üçün açıqdır
        }
        StaffUser user = auth.authenticate(request.getHeader(HEADER));
        request.setAttribute(ATTR, user);
        request.setAttribute(ACTOR, user.getFullName() + " <" + user.getEmail() + ">");

        Set<StaffRole> allowed;
        if (path.equals("/api/staff/me") || path.equals("/api/staff/logout") || path.equals("/api/staff/password")) {
            return true;
        } else if (path.startsWith("/api/staff/users")) {
            allowed = ADMINS;
        } else if (path.equals("/api/site")) {
            allowed = SITE;
        } else {
            allowed = OPERATIONS;
        }
        if (!allowed.contains(user.getRole())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölməyə icazəniz yoxdur");
        }
        return true;
    }
}
