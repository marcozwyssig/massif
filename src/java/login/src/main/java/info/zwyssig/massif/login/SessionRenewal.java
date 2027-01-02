package info.zwyssig.massif.login;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/**
 * Renews the access token of a session when it has expired, and takes over the roles of the new one. So a role that was
 * taken away in Keycloak is gone here after the life of a token, and a session ended in Keycloak ends here.
 *
 * <p>While Keycloak does not answer, people go on working with what they had, for an hour at most. Whatever Keycloak
 * answers other than a new token ends the session.
 */
final class SessionRenewal extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SessionRenewal.class);
    private static final Duration EARLY = Duration.ofSeconds(10);
    private static final Duration PAUSE = Duration.ofSeconds(30);
    private static final Duration WITHOUT_KEYCLOAK = Duration.ofHours(1);
    private static final Set<String> NO_ANSWER = Set.of("invalid_token_response", OAuth2ErrorCodes.SERVER_ERROR,
            OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE);
    private static final String NEXT_TRY = SessionRenewal.class.getName() + ".nextTry";

    private final KeycloakClient keycloak;
    private final OAuth2AuthorizedClientRepository clients;
    private final SecurityContextRepository contexts;

    SessionRenewal(KeycloakClient keycloak, OAuth2AuthorizedClientRepository clients, SecurityContextRepository contexts) {
        this.keycloak = keycloak;
        this.clients = clients;
        this.contexts = contexts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null && SecurityContextHolder.getContext().getAuthentication()
                instanceof OAuth2AuthenticationToken person && expired(person, request)) {
            // A page sends several requests at once, and Keycloak may accept a refresh token only once.
            synchronized (WebUtils.getSessionMutex(session)) {
                renew(person, session, request, response);
            }
        }
        chain.doFilter(request, response);
    }

    private OAuth2AuthorizedClient client(Authentication person, HttpServletRequest request) {
        return clients.loadAuthorizedClient(KeycloakClient.ID, person, request);
    }

    private boolean expired(Authentication person, HttpServletRequest request) {
        OAuth2AuthorizedClient client = client(person, request);
        return client == null || Optional.ofNullable(client.getAccessToken().getExpiresAt())
                .map(end -> end.minus(EARLY).isBefore(Instant.now())).orElse(false);
    }

    private void renew(OAuth2AuthenticationToken person, HttpSession session, HttpServletRequest request,
            HttpServletResponse response) {
        if (!valid(session)) {
            SecurityContextHolder.clearContext(); // another request of this page was refused in the meantime
            return;
        }
        if (!expired(person, request)) {
            takeOver(contexts.loadDeferredContext(request).get().getAuthentication());
            return;
        }
        OAuth2AuthorizedClient old = client(person, request);
        if (old == null || old.getRefreshToken() == null) {
            end(session);
            return;
        }
        boolean mayGoOn = mayGoOn(old.getAccessToken().getExpiresAt(), Instant.now());
        if (mayGoOn && session.getAttribute(NEXT_TRY) instanceof Instant next && Instant.now().isBefore(next)) {
            return;
        }
        OAuth2AccessTokenResponse answer;
        try {
            answer = keycloak.renewal.getTokenResponse(new OAuth2RefreshTokenGrantRequest(keycloak.registration,
                    old.getAccessToken(), old.getRefreshToken()));
        } catch (OAuth2AuthorizationException e) {
            String code = e.getError().getErrorCode();
            if (refused(e) || !mayGoOn) {
                log.info("a session ends, because Keycloak did not renew it: {}", code);
                end(session);
            } else {
                session.setAttribute(NEXT_TRY, Instant.now().plus(PAUSE));
                log.warn("could not renew a session with Keycloak, it goes on and the next try is in {}: {}", PAUSE, code);
            }
            return;
        }
        session.removeAttribute(NEXT_TRY);
        Map<String, Object> idClaims = answer.getAdditionalParameters().get("id_token") instanceof String idToken
                ? KeycloakUserService.claims(idToken) : Map.of();
        OidcUser user = KeycloakUserService.withRoles((OidcUser) person.getPrincipal(),
                answer.getAccessToken().getTokenValue(), idClaims);
        var renewed = new OAuth2AuthenticationToken(user, user.getAuthorities(), KeycloakClient.ID);
        renewed.setDetails(person.getDetails());
        clients.saveAuthorizedClient(new OAuth2AuthorizedClient(keycloak.registration, renewed.getName(),
                answer.getAccessToken(), Optional.ofNullable(answer.getRefreshToken()).orElse(old.getRefreshToken())),
                renewed, request, response);
        contexts.saveContext(takeOver(renewed), request, response);
    }

    /** Spring gives every answer but 400 the same code as no answer at all, so the status decides. */
    private static boolean refused(OAuth2AuthorizationException e) {
        if (e.getCause() instanceof HttpClientErrorException answer) {
            return answer.getStatusCode().value() != 408 && answer.getStatusCode().value() != 429;
        }
        return !NO_ANSWER.contains(e.getError().getErrorCode());
    }

    static boolean mayGoOn(Instant tokenEnd, Instant now) {
        return now.isBefore(tokenEnd.plus(WITHOUT_KEYCLOAK));
    }

    private static boolean valid(HttpSession session) {
        try {
            session.getCreationTime();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static SecurityContext takeOver(Authentication person) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(person);
        SecurityContextHolder.setContext(context);
        return context;
    }

    private static void end(HttpSession session) {
        session.invalidate();
        SecurityContextHolder.clearContext();
    }
}
