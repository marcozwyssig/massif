package info.zwyssig.massif.login;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.util.JSONObjectUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Asks Keycloak how a realm is, anew at every call. It needs no account and no client secret, only reads what Keycloak
 * tells everybody, and never throws because of Keycloak.
 */
public final class KeycloakStatusProbe {

    private final KeycloakRealm realm;
    private final Duration timeout;

    public KeycloakStatusProbe(KeycloakRealm realm) {
        this(realm, Duration.ofSeconds(5));
    }

    KeycloakStatusProbe(KeycloakRealm realm, Duration timeout) {
        this.realm = realm;
        this.timeout = timeout;
    }

    /** What came back: an answer, or the reason why there is none. */
    private sealed interface Reply {

        record Answered(int status, String body) implements Reply {
        }

        record Silent(String reason) implements Reply {
        }
    }

    public KeycloakStatus probe() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(timeout).build();
        try {
            return switch (get(http, realm.backend() + "/.well-known/openid-configuration")) {
                case Reply.Silent(String reason) -> new KeycloakStatus(false, false, false,
                        List.of("Keycloak does not answer at the backend address " + realm.backend() + ": " + reason));
                case Reply.Answered(int status, String body) when status == 200 -> issuer(body)
                        .map(stated -> realm(http, stated))
                        .orElseGet(() -> noRealm("what answers at the backend address " + realm.backend()
                                + " is not a realm of Keycloak"));
                case Reply.Answered(int status, String _) when status == 404 ->
                    noRealm("there is no such realm at the backend address " + realm.backend());
                case Reply.Answered(int status, String _) ->
                    noRealm("the backend address " + realm.backend() + " answers with HTTP " + status);
            };
        } finally {
            http.shutdownNow(); // close() would wait for an answer that never ends
        }
    }

    private static KeycloakStatus noRealm(String problem) {
        return new KeycloakStatus(true, false, false, List.of(problem));
    }

    private KeycloakStatus realm(HttpClient http, String statedIssuer) {
        Optional<String> issuer = statedIssuer.equals(realm.issuer()) ? Optional.empty()
                : Optional.of("the issuer address is set to " + realm.issuer() + ", but Keycloak states "
                        + statedIssuer.replaceAll("\\p{Cntrl}", "?"));
        Optional<String> keys = switch (get(http, realm.forBackend("certs"))) {
            case Reply.Silent(String reason) -> Optional.of("the keys of the realm cannot be read: " + reason);
            case Reply.Answered(int status, String _) when status != 200 ->
                Optional.of("the keys of the realm cannot be read: HTTP " + status);
            case Reply.Answered(int _, String body) -> hasKeyForSignatures(body) ? Optional.empty()
                    : Optional.of("the realm states no keys for checking signatures");
        };
        return new KeycloakStatus(true, true, keys.isEmpty(),
                List.of(issuer, keys).stream().flatMap(Optional::stream).toList());
    }

    private static Optional<String> issuer(String body) {
        try {
            Map<String, Object> json = JSONObjectUtils.parse(body);
            return Optional.ofNullable(json).map(found -> found.get("issuer"))
                    .filter(String.class::isInstance).map(String.class::cast);
        } catch (ParseException e) {
            return Optional.empty();
        }
    }

    private static boolean hasKeyForSignatures(String body) {
        try {
            return JWKSet.parse(body).getKeys().stream()
                    .anyMatch(key -> key.getKeyUse() == null || KeyUse.SIGNATURE.equals(key.getKeyUse()));
        } catch (ParseException e) {
            return false;
        }
    }

    /** The time limit is for the whole answer, not only for its beginning. */
    private Reply get(HttpClient http, String address) {
        CompletableFuture<HttpResponse<String>> answer = http.sendAsync(
                HttpRequest.newBuilder(URI.create(address)).header("Accept", "application/json").build(),
                HttpResponse.BodyHandlers.ofString());
        try {
            HttpResponse<String> response = answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new Reply.Answered(response.statusCode(), response.body());
        } catch (TimeoutException e) {
            answer.cancel(true);
            return new Reply.Silent("no complete answer within " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            return new Reply.Silent(e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            answer.cancel(true);
            Thread.currentThread().interrupt();
            return new Reply.Silent("interrupted");
        }
    }
}
