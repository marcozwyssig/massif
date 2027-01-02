package info.zwyssig.massif.openbao;

import java.time.Duration;
import java.util.Optional;

/**
 * The state of one OpenBao at one moment.
 *
 * @param reachable     whether it answered at all
 * @param sealed        whether it is sealed; empty when it did not say
 * @param tokenAccepted whether it accepts the token; a sealed OpenBao accepts none
 * @param tokenLeft     how long the token is still valid; empty when it never runs out or is not accepted
 * @param issuer        the issuing certificate; empty when the product named no issuer or it could not be read
 * @param detail        what the token check came to, or why there was no answer; for a person to read
 */
public record OpenBaoStatus(boolean reachable, Optional<Boolean> sealed, boolean tokenAccepted,
        Optional<Duration> tokenLeft, Optional<IssuingCertificate> issuer, String detail) {
}
