package info.zwyssig.massif.login;

import info.zwyssig.massif.login.Caller.Kind;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

/** Reads the caller from Spring Security. Whoever came in by another way than the three of this library is nobody. */
final class SecurityContextCaller implements CurrentCaller {

    private static final String USER_NAME = "preferred_username";

    @Override
    public Caller current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return Caller.nobody();
        }
        return switch (authentication) {
            case OAuth2AuthenticationToken browser when browser.getPrincipal() instanceof OidcUser user ->
                person(name(user), browser);
            case JwtAuthenticationToken token ->
                person(name(token.getToken()), token);
            case PreAuthenticatedAuthenticationToken certificate
                    when MachineFilter.isMachine(certificate) ->
                new Caller(Kind.MACHINE, certificate.getName(), Set.of());
            default -> Caller.nobody();
        };
    }

    private static Caller person(String name, Authentication authentication) {
        return new Caller(Kind.PERSON, name, KeycloakRoles.of(authentication.getAuthorities()));
    }

    static String name(OidcUser user) {
        return name(user.getClaims().get(USER_NAME), user.getName());
    }

    /** Null if the token names nobody. */
    static String name(Jwt token) {
        return name(token.getClaims().get(USER_NAME), token.getSubject());
    }

    /** The user name, or the id of the account when the token has none. */
    private static String name(Object userName, String id) {
        return Optional.ofNullable(userName).filter(String.class::isInstance).map(String.class::cast)
                .filter(name -> !name.isBlank()).orElse(id);
    }
}
