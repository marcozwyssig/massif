package info.zwyssig.massif.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.util.UrlUtils;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Sends the browser on to Keycloak, which ends its own session and sends it back to the start page. Without a session
 * here there is no ID token to show, and Keycloak asks the person first.
 */
final class KeycloakSignOut implements LogoutSuccessHandler {

    private final LoginSettings settings;
    private final RedirectStrategy redirects;

    KeycloakSignOut(LoginSettings settings, RedirectStrategy redirects) {
        this.settings = settings;
        this.redirects = redirects;
    }

    @Override
    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response, Authentication person)
            throws IOException {
        String home = UrlUtils.buildFullRequestUrl(request.getScheme(), request.getServerName(), request.getServerPort(),
                request.getContextPath() + "/", null);
        var target = UriComponentsBuilder.fromUriString(settings.realm().forBrowser("logout"))
                .queryParam("client_id", encoded(settings.clientId()))
                .queryParam("post_logout_redirect_uri", encoded(home));
        if (person != null && person.getPrincipal() instanceof OidcUser user) {
            target.queryParam("id_token_hint", encoded(user.getIdToken().getTokenValue()));
        }
        redirects.sendRedirect(request, response, target.build(true).toUriString());
    }

    private static String encoded(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }
}
