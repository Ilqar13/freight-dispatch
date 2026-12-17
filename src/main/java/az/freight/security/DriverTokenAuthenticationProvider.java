package az.freight.security;

import az.freight.entity.Driver;
import az.freight.service.DriverAuthService;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Sürücü: ROLE_DRIVER (aktiv olmayan sürücü servisdə 401 alır). */
class DriverTokenAuthenticationProvider extends RealmTokenAuthenticationProvider<Driver> {

    private final DriverAuthService auth;

    DriverTokenAuthenticationProvider(DriverAuthService auth) {
        super(Realm.DRIVER);
        this.auth = auth;
    }

    @Override
    protected Driver load(String token) {
        return auth.authenticate(token);
    }

    @Override
    protected Collection<? extends GrantedAuthority> authorities(Driver d) {
        return List.of(new SimpleGrantedAuthority("ROLE_DRIVER"));
    }
}
