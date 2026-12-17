package az.freight.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import az.freight.exception.ApiException;
import az.freight.service.StaffAuthService;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class SecurityUnitTest {

    private final RoleHierarchy hierarchy = SecurityConfig.roleHierarchy();

    private Set<String> reachable(StaffRole role) {
        return hierarchy.getReachableGrantedAuthorities(List.of(new SimpleGrantedAuthority("ROLE_" + role)))
                .stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    @Test
    void hierarchyMatchesOldInterceptorRules() {
        assertThat(reachable(StaffRole.SUPER_ADMIN)).contains("ROLE_ADMIN", "ROLE_DISPATCHER", "ROLE_EDITOR", "ROLE_STAFF");
        assertThat(reachable(StaffRole.ADMIN)).contains("ROLE_DISPATCHER", "ROLE_EDITOR", "ROLE_STAFF")
                .doesNotContain("ROLE_SUPER_ADMIN");
        assertThat(reachable(StaffRole.DISPATCHER)).containsExactlyInAnyOrder("ROLE_DISPATCHER", "ROLE_STAFF");
        assertThat(reachable(StaffRole.EDITOR)).containsExactlyInAnyOrder("ROLE_EDITOR", "ROLE_STAFF");
    }

    @Test
    void everyStaffRoleIsInHierarchy() {
        for (StaffRole r : StaffRole.values()) {
            assertThat(reachable(r)).as(r.name()).contains("ROLE_STAFF");
        }
    }

    @Test
    void staffProviderGrantsExpandedRolesAndErasesToken() {
        StaffAuthService auth = mock(StaffAuthService.class);
        StaffUser user = new StaffUser();
        user.setRole(StaffRole.ADMIN);
        when(auth.authenticate("good")).thenReturn(user);

        var provider = new StaffTokenAuthenticationProvider(auth, hierarchy);
        Authentication result = provider.authenticate(TokenAuthentication.unauthenticated(Realm.STAFF, "good"));

        assertThat(result.isAuthenticated()).isTrue();
        assertThat(result.getPrincipal()).isSameAs(user);
        assertThat(result.getCredentials()).isNull();
        assertThat(result.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_ADMIN", "ROLE_DISPATCHER", "ROLE_EDITOR", "ROLE_STAFF");
    }

    @Test
    void staffProviderTurnsServiceErrorIntoBadCredentials() {
        StaffAuthService auth = mock(StaffAuthService.class);
        when(auth.authenticate("old")).thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "Sessiyanın vaxtı bitib"));

        var provider = new StaffTokenAuthenticationProvider(auth, hierarchy);
        assertThatThrownBy(() -> provider.authenticate(TokenAuthentication.unauthenticated(Realm.STAFF, "old")))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Sessiyanın vaxtı bitib");
    }

    @Test
    void providerIgnoresOtherRealms() {
        var provider = new StaffTokenAuthenticationProvider(mock(StaffAuthService.class), hierarchy);
        assertThat(provider.authenticate(TokenAuthentication.unauthenticated(Realm.CUSTOMER, "x"))).isNull();
    }

    @Test
    void unauthenticatedTokenIsNotTrusted() {
        TokenAuthentication a = TokenAuthentication.unauthenticated(Realm.DRIVER, "t");
        assertThat(a.isAuthenticated()).isFalse();
        assertThat(a.getAuthorities()).isEmpty();
    }
}
