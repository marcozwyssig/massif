package info.zwyssig.massif.login;

import java.util.Set;

/**
 * Who makes a request.
 *
 * @param kind  a person, a machine, or nobody who is known
 * @param name  the user name of a person, the name in the certificate of a machine, empty for nobody
 * @param roles the codes of the person's roles in Keycloak, in lower case; empty for a machine and for nobody
 */
public record Caller(Kind kind, String name, Set<String> roles) {

    public enum Kind {
        PERSON, MACHINE, NOBODY
    }

    private static final Caller NOBODY = new Caller(Kind.NOBODY, "", Set.of());

    public Caller {
        roles = Set.copyOf(roles);
    }

    /** Somebody who has not signed in. Has no role; none is assumed. */
    public static Caller nobody() {
        return NOBODY;
    }

    public boolean signedIn() {
        return kind != Kind.NOBODY;
    }
}
