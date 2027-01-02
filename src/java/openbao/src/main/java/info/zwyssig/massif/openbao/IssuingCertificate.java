package info.zwyssig.massif.openbao;

import java.time.Instant;

/**
 * The public certificate of the authority that issues certificates in an OpenBao.
 *
 * @param subject     its distinguished name
 * @param fingerprint SHA-256 over the certificate, as upper-case hex pairs with colons
 * @param validUntil  when it runs out
 * @param pem         the certificate alone, encoded anew, so nothing else of OpenBao's answer is in it
 */
public record IssuingCertificate(String subject, String fingerprint, Instant validUntil, String pem) {
}
