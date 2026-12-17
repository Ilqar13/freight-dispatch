package az.freight.security;

import az.freight.entity.StaffUser;
import az.freight.service.StaffAuthService;
import java.util.Collection;
import java.util.List;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** İşçi: ROLE_&lt;rol&gt; + iyerarxiyadan gələn bütün rollar (ADMIN → DISPATCHER, EDITOR, STAFF). */
class StaffTokenAuthenticationProvider extends RealmTokenAuthenticationProvider<StaffUser> {

    private final StaffAuthService auth;
    private final RoleHierarchy hierarchy;

    StaffTokenAuthenticationProvider(StaffAuthService auth, RoleHierarchy hierarchy) {
        super(Realm.STAFF);
        this.auth = auth;
        this.hierarchy = hierarchy;
    }

    @Override
    protected StaffUser load(String token) {
        return auth.authenticate(token);
    }

    @Override
    protected Collection<? extends GrantedAuthority> authorities(StaffUser u) {
        // Bütün çatan rollar tokenə yazılır: URL və method qaydaları iyerarxiyadan asılı qalmır
        return hierarchy.getReachableGrantedAuthorities(List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole().name())));
    }
}
