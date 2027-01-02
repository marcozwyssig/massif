package info.zwyssig.massif.openbao;

import java.time.Duration;

/**
 * How long a token is still valid.
 *
 * @param remaining the time left; zero when OpenBao names none
 * @param period    the time a renewal gives it again; zero for a token without a period
 */
public record TokenStatus(Duration remaining, Duration period) {

    /** Whether the share of the period has passed. Without a period it is always due, rather than never. */
    boolean due(double share) {
        if (!period.isPositive()) {
            return true;
        }
        return remaining.toSeconds() <= Math.round(period.toSeconds() * (1 - share));
    }
}
