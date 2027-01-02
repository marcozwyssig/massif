package info.zwyssig.massif.login;

import java.util.List;
import java.util.Optional;

/**
 * The API of the product, as a bean of the product. On these paths a session of the browser does not count: each
 * request brings its own proof.
 *
 * @param paths  patterns of the paths that are the API, such as {@code /api/**}
 * @param tokens which tokens of people are accepted; empty if none are
 */
public record ApiSettings(List<String> paths, Optional<Tokens> tokens) {

    /**
     * @param realm    who issues the tokens
     * @param audience the name of this API in them, so that a token made for another application is refused
     */
    public record Tokens(KeycloakRealm realm, String audience) {

        public Tokens {
            if (realm == null) {
                throw new IllegalArgumentException("the token check of the API has no realm");
            }
            if (audience == null || audience.isBlank()) {
                throw new IllegalArgumentException("the token check of the API has no audience");
            }
        }
    }

    public ApiSettings {
        paths = List.copyOf(paths);
        if (paths.isEmpty()) {
            throw new IllegalArgumentException("the API has no paths");
        }
    }

    /** An API for people with a token of this realm, made for this audience. */
    public ApiSettings(List<String> paths, KeycloakRealm realm, String audience) {
        this(paths, Optional.of(new Tokens(realm, audience)));
    }

    /** An API that accepts no token. */
    public static ApiSettings withoutTokens(List<String> paths) {
        return new ApiSettings(paths, Optional.empty());
    }
}
