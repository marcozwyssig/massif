package info.zwyssig.massif.login;

import java.time.Instant;
import java.util.Optional;

/**
 * Somebody tried to get in. Holds neither a token nor a password.
 *
 * @param time    when
 * @param way     how
 * @param name    the user name or the name of the machine; empty if it is not known for certain
 * @param failure why it failed; empty if it succeeded
 */
public record SignInAttempt(Instant time, Way way, Optional<String> name, Optional<String> failure) {

    public enum Way {
        BROWSER, TOKEN, CERTIFICATE
    }

    public boolean succeeded() {
        return failure.isEmpty();
    }
}
