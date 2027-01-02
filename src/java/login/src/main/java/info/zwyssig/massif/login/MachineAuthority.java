package info.zwyssig.massif.login;

import org.springframework.security.core.GrantedAuthority;

/**
 * Marks a machine that proved its name with a client certificate. A type of its own, so that no role in Keycloak,
 * whatever its name, makes a person look like a machine.
 */
public record MachineAuthority() implements GrantedAuthority {

    public static final String NAME = "MACHINE";

    @Override
    public String getAuthority() {
        return NAME;
    }
}
