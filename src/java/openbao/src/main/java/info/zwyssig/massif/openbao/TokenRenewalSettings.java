package info.zwyssig.massif.openbao;

import java.time.Duration;
import java.util.List;

/**
 * The tokens that massif keeps valid for a product, as a bean of the product.
 *
 * @param tokens   the tokens; an empty one is skipped, and the same one given twice is renewed once, under the first name
 * @param share    the share of a token's period after which it is renewed, between 0 and 1
 * @param interval the time between two checks, and before the first one
 */
public record TokenRenewalSettings(List<NamedToken> tokens, double share, Duration interval) {

    public static final double DEFAULT_SHARE = 0.66;
    public static final Duration DEFAULT_INTERVAL = Duration.ofHours(6);

    /** A token, as the {@link OpenBao} that uses it, and its name for the log. */
    public record NamedToken(String name, OpenBao openBao) {
    }

    public TokenRenewalSettings {
        tokens = List.copyOf(tokens);
        if (!(share > 0 && share < 1)) {
            throw new IllegalArgumentException("the share must be between 0 and 1, was " + share);
        }
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("the interval must be longer than zero, was " + interval);
        }
    }

    /** With the default share and interval. */
    public TokenRenewalSettings(List<NamedToken> tokens) {
        this(tokens, DEFAULT_SHARE, DEFAULT_INTERVAL);
    }
}
