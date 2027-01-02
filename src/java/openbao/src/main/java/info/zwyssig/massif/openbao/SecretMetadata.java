package info.zwyssig.massif.openbao;

import java.time.Instant;
import java.util.Optional;

/**
 * What the store knows about a secret without showing it.
 *
 * @param currentVersion the number of the newest version; 0 when only metadata was written
 * @param updated        when the secret was last written, or empty when the store names no readable time
 */
public record SecretMetadata(long currentVersion, Optional<Instant> updated) {
}
