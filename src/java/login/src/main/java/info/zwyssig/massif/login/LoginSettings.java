package info.zwyssig.massif.login;

import java.util.List;

/**
 * Signing in with the browser, as a bean of the product.
 *
 * @param realm        where the users are
 * @param clientId     the name of this application in the realm
 * @param clientSecret its secret there
 * @param publicPaths  patterns of paths that are open to everybody, such as {@code /actuator/health/**}
 */
public record LoginSettings(KeycloakRealm realm, String clientId, String clientSecret, List<String> publicPaths) {

    public LoginSettings {
        if (realm == null) {
            throw new IllegalArgumentException("the login has no realm");
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("the login has no client id");
        }
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalArgumentException("the login has no client secret");
        }
        publicPaths = List.copyOf(publicPaths);
    }

    /** Without the client secret. */
    @Override
    public String toString() {
        return "LoginSettings[realm=" + realm + ", clientId=" + clientId + ", clientSecret=***, publicPaths=" + publicPaths
                + "]";
    }
}
