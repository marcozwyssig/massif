package info.zwyssig.massif.login;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** The realm roles in a token of Keycloak, and as what Spring Security carries them. */
final class KeycloakRoles {

    /** What Spring Security's {@code hasRole} looks for. */
    private static final String PREFIX = "ROLE_";

    private KeycloakRoles() {
    }

    /** The role codes in lower case, or empty when the claims do not speak of realm roles at all. */
    static Optional<Set<String>> in(Map<String, Object> claims) {
        if (!(claims.get("realm_access") instanceof Map<?, ?> access) || !(access.get("roles") instanceof Collection<?> roles)) {
            return Optional.empty();
        }
        return Optional.of(roles.stream().filter(String.class::isInstance)
                .map(role -> ((String) role).strip().toLowerCase(Locale.ROOT))
                .filter(role -> !role.isEmpty() && !keycloaksOwn(role))
                .collect(Collectors.toUnmodifiableSet()));
    }

    /** Every account of a realm has these; they say nothing about the product. */
    private static boolean keycloaksOwn(String role) {
        return role.equals("offline_access") || role.equals("uma_authorization") || role.startsWith("default-roles-");
    }

    static List<GrantedAuthority> authorities(Set<String> roles) {
        return roles.stream().<GrantedAuthority>map(role -> new SimpleGrantedAuthority(PREFIX + role)).toList();
    }

    /** The authorities that are no role. */
    static List<GrantedAuthority> others(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().<GrantedAuthority>map(authority -> authority)
                .filter(authority -> authority.getAuthority() == null || !authority.getAuthority().startsWith(PREFIX)).toList();
    }

    static Set<String> of(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority)
                .filter(name -> name != null && name.startsWith(PREFIX)).map(name -> name.substring(PREFIX.length()))
                .collect(Collectors.toUnmodifiableSet());
    }
}
