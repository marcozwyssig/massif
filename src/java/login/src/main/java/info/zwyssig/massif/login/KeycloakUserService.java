package info.zwyssig.massif.login;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import java.text.ParseException;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * Makes a person out of a sign-in in the browser. Keycloak puts the realm roles into the access token only, which
 * Spring Security does not look into; a realm can be set up to put them into the ID token or the user information too.
 */
public class KeycloakUserService extends OidcUserService {

    private static final Logger log = LoggerFactory.getLogger(KeycloakUserService.class);

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcUser user = super.loadUser(request);
        OidcUser person = withRoles(user, request.getAccessToken().getTokenValue(), user.getClaims());
        if (KeycloakRoles.of(person.getAuthorities()).isEmpty()) {
            log.warn("{} signed in without a role of the realm, so nothing that needs one is allowed",
                    SecurityContextCaller.name(user).replaceAll("\\p{Cntrl}", "?"));
        }
        return person;
    }

    /**
     * The same person with the roles of this access token, instead of those they had.
     *
     * @param idClaims what Keycloak said about the person together with this token. It counts if the token does not speak
     *                 of roles, which is also so for somebody who has none.
     */
    static OidcUser withRoles(OidcUser user, String accessToken, Map<String, Object> idClaims) {
        Set<String> roles = KeycloakRoles.in(claims(accessToken)).or(() -> KeycloakRoles.in(idClaims))
                .orElse(Set.of());
        Set<GrantedAuthority> authorities = new LinkedHashSet<>(KeycloakRoles.others(user.getAuthorities()));
        authorities.addAll(KeycloakRoles.authorities(roles));
        return new DefaultOidcUser(authorities, user.getIdToken(), user.getUserInfo());
    }

    /**
     * The signature is not checked here: this token did not pass through the browser, it came from Keycloak itself in
     * answer to our own request. One that is no JWT has no claims to read.
     */
    static Map<String, Object> claims(String token) {
        try {
            return Optional.ofNullable(JWTParser.parse(token).getJWTClaimsSet()).map(JWTClaimsSet::getClaims)
                    .orElse(Map.of());
        } catch (ParseException e) {
            return Map.of(); // the exception could quote the token
        }
    }
}
