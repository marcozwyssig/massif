package info.zwyssig.massif.login;

import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Makes a person out of a token that Spring Security has already checked. */
public class KeycloakTokenConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt token) {
        Set<String> roles = KeycloakRoles.in(token.getClaims()).orElse(Set.of());
        return new JwtAuthenticationToken(token, KeycloakRoles.authorities(roles));
    }
}
