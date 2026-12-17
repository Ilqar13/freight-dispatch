package az.freight.security;

import java.util.Collection;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

/**
 * Başlıqdakı opaque token ilə autentifikasiya. Token bazada yalnız SHA-256 hash kimi saxlanır və istənilən an
 * ləğv oluna bilər (logout, parol dəyişikliyi, admin sıfırlaması) — JWT-dən fərqli olaraq oğurlanan token
 * müddəti bitənə qədər işləmir.
 *
 * <p>İki hal: autentifikasiyadan əvvəl (yalnız realm + token) və sonra (hesab + səlahiyyətlər, token silinib).
 */
public final class TokenAuthentication extends AbstractAuthenticationToken {

    private final Realm realm;
    private final Object account;
    private String token;

    private TokenAuthentication(Realm realm, Object account, String token, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.realm = realm;
        this.account = account;
        this.token = token;
    }

    /** Filtrdən: hələ yoxlanmayıb. */
    public static TokenAuthentication unauthenticated(Realm realm, String token) {
        return new TokenAuthentication(realm, null, token, List.of());
    }

    /** Provider-dən: yoxlanıb. */
    public static TokenAuthentication authenticated(Realm realm, Object account, Collection<? extends GrantedAuthority> authorities) {
        TokenAuthentication a = new TokenAuthentication(realm, account, null, authorities);
        a.setAuthenticated(true);
        return a;
    }

    public Realm realm() {
        return realm;
    }

    /** {@code StaffUser}, {@code Customer} və ya {@code Driver}. */
    @Override
    public Object getPrincipal() {
        return account;
    }

    @Override
    public Object getCredentials() {
        return token;
    }

    @Override
    public void eraseCredentials() {
        super.eraseCredentials();
        token = null;
    }

    @Override
    public String getName() {
        return realm + ":" + (account == null ? "?" : AccountNames.of(account));
    }

    @Override
    public boolean equals(Object o) {
        return super.equals(o) && o instanceof TokenAuthentication t && t.realm == realm;
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + realm.hashCode();
    }
}
