package az.freight.security;

import az.freight.entity.Customer;
import az.freight.service.CustomerAuthService;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Müştəri: ROLE_CUSTOMER (bloklanmış müştəri servisdə 401 alır). */
class CustomerTokenAuthenticationProvider extends RealmTokenAuthenticationProvider<Customer> {

    private final CustomerAuthService auth;

    CustomerTokenAuthenticationProvider(CustomerAuthService auth) {
        super(Realm.CUSTOMER);
        this.auth = auth;
    }

    @Override
    protected Customer load(String token) {
        return auth.authenticate(token);
    }

    @Override
    protected Collection<? extends GrantedAuthority> authorities(Customer c) {
        return List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
