package info.zwyssig.massif.openbao;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Asks an OpenBao how it is, anew at every call. It only reads, and it never throws because of OpenBao: one that is
 * down, sealed or half set up gives a status that says so.
 */
public class OpenBaoStatusProbe {

    private static final String PEM_BEGIN = "-----BEGIN CERTIFICATE-----\n";
    private static final String PEM_END = "\n-----END CERTIFICATE-----\n";

    private final OpenBao openBao;
    private final Optional<String> issuerPath;

    /** For a product that issues no certificates with OpenBao. */
    public OpenBaoStatusProbe(OpenBao openBao) {
        this.openBao = openBao;
        this.issuerPath = Optional.empty();
    }

    /** @param issuerMount where the issuing certificate authority is mounted */
    public OpenBaoStatusProbe(OpenBao openBao, String issuerMount) {
        SecretLocation.check("mount", issuerMount);
        this.openBao = openBao;
        this.issuerPath = Optional.of(SecretLocation.encoded(issuerMount) + "/cert/ca");
    }

    public OpenBaoStatus probe() {
        Answer<HttpResponse<String>> lookup = openBao.exchange("auth/token/lookup-self", true);
        if (!(lookup instanceof Answer.Found<HttpResponse<String>>(HttpResponse<String> token))) {
            String reason = lookup instanceof Answer.Unavailable<?>(String why) ? why : "no answer";
            return new OpenBaoStatus(false, Optional.empty(), false, Optional.empty(), Optional.empty(), reason);
        }
        boolean accepted = token.statusCode() == 200;
        return new OpenBaoStatus(true, sealed(), accepted,
                accepted ? timeLeft(token.body()) : Optional.empty(),
                accepted ? issuerPath.flatMap(this::issuer) : Optional.empty(),
                "HTTP " + token.statusCode());
    }

    /** OpenBao tells this to everybody, so the token stays out of it. */
    private Optional<Boolean> sealed() {
        return body("sys/seal-status", false).flatMap(OpenBao::json).map(json -> json.path("sealed"))
                .filter(JsonNode::isBoolean).map(JsonNode::booleanValue);
    }

    private static Optional<Duration> timeLeft(String lookup) {
        return OpenBao.json(lookup).flatMap(json -> OpenBao.tokenStatus(json.path("data")))
                .map(TokenStatus::remaining).filter(Duration::isPositive);
    }

    private Optional<IssuingCertificate> issuer(String path) {
        return body(path, true).flatMap(OpenBaoStatusProbe::certificate);
    }

    private Optional<String> body(String path, boolean withToken) {
        return openBao.exchange(path, withToken) instanceof Answer.Found<HttpResponse<String>>(HttpResponse<String> r)
                && r.statusCode() == 200 ? Optional.of(r.body()) : Optional.empty();
    }

    /** OpenBao answers with the certificate alone or with JSON around it. */
    private static Optional<IssuingCertificate> certificate(String body) {
        String pem = OpenBao.json(body).map(json -> json.path("data").path("certificate"))
                .filter(JsonNode::isString).map(JsonNode::stringValue).orElse(body);
        try {
            var certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8)));
            byte[] der = certificate.getEncoded();
            return Optional.of(new IssuingCertificate(
                    certificate.getSubjectX500Principal().getName(),
                    HexFormat.ofDelimiter(":").withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(der)),
                    certificate.getNotAfter().toInstant(),
                    PEM_BEGIN + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der) + PEM_END));
        } catch (GeneralSecurityException e) {
            return Optional.empty();
        }
    }
}
