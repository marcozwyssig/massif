package info.zwyssig.massif.login;

import info.zwyssig.massif.login.SignInAttempt.Way;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/** Hands each attempt to sign in to the product. */
final class SignInReports {

    private static final Logger log = LoggerFactory.getLogger(SignInReports.class);

    private final ObjectProvider<SignInListener> listeners;
    private final Seen seen = new Seen(10_000);

    SignInReports(ObjectProvider<SignInListener> listeners) {
        this.listeners = listeners;
    }

    /** Spring publishes this once for a sign-in and not for the session that follows. */
    @EventListener
    void signedIn(InteractiveAuthenticationSuccessEvent event) {
        if (event.getAuthentication() instanceof OAuth2AuthenticationToken person
                && KeycloakClient.ID.equals(person.getAuthorizedClientRegistrationId())
                && person.getPrincipal() instanceof OidcUser user) {
            deliver(Way.BROWSER, Optional.of(SecurityContextCaller.name(user)), Optional.empty());
        }
    }

    void failedInTheBrowser(String reason) {
        deliver(Way.BROWSER, Optional.empty(), Optional.of(reason));
    }

    void token(String token, Optional<String> name, Optional<String> failure) {
        oncePerProof(Way.TOKEN, token.getBytes(StandardCharsets.UTF_8), name, failure);
    }

    void certificate(byte[] certificate, Optional<String> name, Optional<String> failure) {
        oncePerProof(Way.CERTIFICATE, certificate, name, failure);
    }

    /** The proof comes with every request. Only its hash is kept. */
    private void oncePerProof(Way way, byte[] proof, Optional<String> name, Optional<String> failure) {
        String key = way + " " + hash(proof) + " " + failure.orElse("");
        if (seen.isNew(key, Instant.now()) && !deliver(way, name, failure)) {
            seen.forget(key);
        }
    }

    private boolean deliver(Way way, Optional<String> name, Optional<String> failure) {
        var attempt = new SignInAttempt(Instant.now(), way, name, failure);
        boolean delivered = true;
        for (SignInListener listener : listeners.orderedStream().toList()) {
            try {
                listener.attempted(attempt);
            } catch (RuntimeException e) {
                delivered = false;
                log.error("the product failed to record an attempt to sign in by {}", way, e);
            }
        }
        return delivered;
    }

    private static String hash(byte[] proof) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(proof));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }

    /** What was reported within the last hour, up to a number, so that made-up tokens cannot fill the memory. */
    static final class Seen {

        private static final Duration REMEMBERED = Duration.ofHours(1);
        private final Map<String, Instant> reported = new LinkedHashMap<>();
        private final int limit;

        Seen(int limit) {
            this.limit = limit;
        }

        synchronized boolean isNew(String key, Instant now) {
            Instant before = reported.get(key);
            if (before != null && now.isBefore(before.plus(REMEMBERED))) {
                return false;
            }
            reported.remove(key);
            reported.put(key, now);
            if (reported.size() > limit) {
                reported.remove(reported.keySet().iterator().next());
            }
            return true;
        }

        synchronized void forget(String key) {
            reported.remove(key);
        }
    }
}
