package info.zwyssig.massif.login;

import java.util.List;

/**
 * The state of a realm of Keycloak at one moment.
 *
 * @param reachable    whether Keycloak answered at all
 * @param realmFound   whether it has the realm
 * @param keysReadable whether its keys for checking signatures can be read
 * @param problems     what does not fit and which setting it is about, for a person to read; empty if all is well
 */
public record KeycloakStatus(boolean reachable, boolean realmFound, boolean keysReadable, List<String> problems) {

    public KeycloakStatus {
        problems = List.copyOf(problems);
    }

    /** Whether people can sign in, as far as it can be told without an account. */
    public boolean ready() {
        return problems.isEmpty();
    }
}
