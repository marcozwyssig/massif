package info.zwyssig.massif.login;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Where a realm of Keycloak is. A browser and a container may reach the same Keycloak under different names, so there
 * are two addresses, both up to and including the realm: {@code https://login.example/realms/app}.
 *
 * @param issuer  the address Keycloak states in its tokens, which is the one browsers use
 * @param backend the address at which this application reaches it
 */
public record KeycloakRealm(String issuer, String backend) {

    public KeycloakRealm {
        issuer = checked("issuer", issuer);
        backend = checked("backend", backend);
    }

    /** For a Keycloak with one address for everybody. */
    public KeycloakRealm(String address) {
        this(address, address);
    }

    private static String checked(String what, String address) {
        URI uri;
        try {
            uri = new URI(address == null ? "" : address.strip());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("the " + what + " address of Keycloak is not a valid URL");
        }
        boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
        if (!http || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !uri.getRawPath().matches(".*/realms/[^/]+/*")) {
            throw new IllegalArgumentException("the " + what + " address of Keycloak must be an http or https URL that"
                    + " ends with /realms/ and the name of the realm");
        }
        return uri.toString().replaceAll("/+$", "");
    }

    /** What the browser opens. */
    String forBrowser(String endpoint) {
        return issuer + "/protocol/openid-connect/" + endpoint;
    }

    /** What this application calls. */
    String forBackend(String endpoint) {
        return backend + "/protocol/openid-connect/" + endpoint;
    }
}
