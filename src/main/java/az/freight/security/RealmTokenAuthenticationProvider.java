package az.freight.security;

import az.freight.exception.ApiException;
import java.util.Collection;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;

/**
 * Bir realmın tokenini yoxlayan provider. Sessiya axtarışı, müddət və hesab statusu mövcud auth servislərindədir
 * (bir mənbə); burada nəticə Spring Security dilinə çevrilir. Başqa realmın tokeni üçün null qaytarır —
 * ProviderManager növbəti provider-ə keçir.
 */
abstract class RealmTokenAuthenticationProvider<A> implements AuthenticationProvider {

    private final Realm realm;

    RealmTokenAuthenticationProvider(Realm realm) {
        this.realm = realm;
    }

    /** Etibarsızdırsa ApiException (401) atır. */
    protected abstract A load(String token);

    protected abstract Collection<? extends GrantedAuthority> authorities(A account);

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        TokenAuthentication request = (TokenAuthentication) authentication;
        if (request.realm() != realm) return null;
        Object token = request.getCredentials();
        if (!(token instanceof String t) || t.isBlank()) {
            throw new BadCredentialsException("Giriş tələb olunur");
        }
        A account;
        try {
            account = load(t);
        } catch (ApiException e) {
            throw new BadCredentialsException(e.getMessage());
        }
        TokenAuthentication result = TokenAuthentication.authenticated(realm, account, authorities(account));
        result.setDetails(request.getDetails());
        return result;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return TokenAuthentication.class.isAssignableFrom(authentication);
    }
}
