package info.zwyssig.massif.openbao;

import java.time.Duration;

/**
 * A secret the application needs before Spring makes any bean, such as the password of its database.
 *
 * @param property the Spring property that gets the value, such as {@code spring.datasource.password}
 * @param openBao  where to read it
 * @param location the secret
 * @param field    the field of the secret that holds the value
 * @param maxWait     how long to wait for the secret, because OpenBao may be set up at the same time as the application
 * @param pause    the time between two tries
 */
public record EarlySecret(String property, OpenBaoSettings openBao, SecretLocation location, String field,
        Duration maxWait, Duration pause) {

    public static final Duration DEFAULT_WAIT = Duration.ofMinutes(15);
    public static final Duration DEFAULT_PAUSE = Duration.ofSeconds(1);

    public EarlySecret {
        if (maxWait.isNegative() || !pause.isPositive()) {
            throw new IllegalArgumentException("the wait must not be negative and the pause must be longer than zero");
        }
    }

    /** With the default wait and pause. */
    public EarlySecret(String property, OpenBaoSettings openBao, SecretLocation location, String field) {
        this(property, openBao, location, field, DEFAULT_WAIT, DEFAULT_PAUSE);
    }
}
