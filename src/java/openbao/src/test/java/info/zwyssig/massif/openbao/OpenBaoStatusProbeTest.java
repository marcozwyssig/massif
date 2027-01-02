package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenBaoStatusProbeTest {

    private static final String TOKEN = "hidden-token";
    private static final String SEAL = "/v1/sys/seal-status";
    private static final String LOOKUP = "/v1/auth/token/lookup-self";
    private static final String ISSUER = "/v1/pki-int/cert/ca";

    private record Reply(int status, String body) {
    }

    private final Map<String, Reply> replies = new HashMap<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<String> askedWithToken = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void aHealthyOpenBao() throws IOException {
        replies.put(SEAL, new Reply(200, "{\"sealed\":false}"));
        replies.put(LOOKUP, new Reply(200, "{\"data\":{\"ttl\":3600,\"period\":7200,\"id\":\"" + TOKEN + "\"}}"));
        replies.put(ISSUER, new Reply(200, pem()));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            asked.add(path);
            if (exchange.getRequestHeaders().containsKey("X-Vault-Token")) {
                askedWithToken.add(path);
            }
            Reply reply = replies.getOrDefault(path, new Reply(404, "{}"));
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static String pem() throws IOException {
        try (var in = OpenBaoStatusProbeTest.class.getResourceAsStream("issuer.pem")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private OpenBao openBao() {
        return new OpenBao(new OpenBaoSettings("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN,
                Duration.ofSeconds(5)));
    }

    private OpenBaoStatus probe() {
        OpenBaoStatus status = new OpenBaoStatusProbe(openBao(), "pki-int").probe();
        assertThat(status.toString()).doesNotContain(TOKEN);
        return status;
    }

    @Test
    void aHealthyOpenBaoShowsEverything() throws IOException {
        OpenBaoStatus status = probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.sealed()).contains(false);
        assertThat(status.tokenAccepted()).isTrue();
        assertThat(status.tokenLeft()).contains(Duration.ofHours(1));
        assertThat(status.detail()).isEqualTo("HTTP 200");
        IssuingCertificate issuer = status.issuer().orElseThrow();
        assertThat(issuer.subject()).contains("CN=test issuer");
        assertThat(issuer.fingerprint()).isEqualTo("14:5A:18:2B:FA:03:FA:DD:E1:CF:40:84:00:DD:EB:0A:98:22:4B:25:6C:3C:FF:DC:43:56:F8:B7:E2:94:5C:B1");
        assertThat(issuer.validUntil()).isEqualTo(Instant.parse("2046-12-28T12:47:38Z"));
        assertThat(issuer.pem()).isEqualTo(pem());
    }

    @Test
    void theSealIsAskedWithoutTheToken() {
        probe();

        assertThat(asked).contains(SEAL);
        assertThat(askedWithToken).doesNotContain(SEAL).contains(LOOKUP);
    }

    @Test
    void anOpenBaoThatIsNotThereIsNotReachable() {
        server.stop(0);

        OpenBaoStatus status = probe();

        assertThat(status.reachable()).isFalse();
        assertThat(status.sealed()).isEmpty();
        assertThat(status.tokenAccepted()).isFalse();
        assertThat(status.issuer()).isEmpty();
        assertThat(status.detail()).isNotBlank();
    }

    @Test
    void aSealedOpenBaoIsReachableAndSealed() {
        replies.put(SEAL, new Reply(200, "{\"sealed\":true}"));
        replies.put(LOOKUP, new Reply(503, "{\"errors\":[\"Vault is sealed\"]}"));

        OpenBaoStatus status = probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.sealed()).contains(true);
        assertThat(status.tokenAccepted()).isFalse();
        assertThat(status.detail()).isEqualTo("HTTP 503");
    }

    @Test
    void aRefusedTokenLeavesTheSealReadableAndTheIssuerUnasked() {
        replies.put(LOOKUP, new Reply(403, "{}"));

        OpenBaoStatus status = probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.sealed()).contains(false);
        assertThat(status.tokenAccepted()).isFalse();
        assertThat(status.tokenLeft()).isEmpty();
        assertThat(asked).doesNotContain(ISSUER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"data\":{\"ttl\":0}}", "{\"data\":{}}", "no json"})
    void anAcceptedTokenWithoutAnEndHasNoTimeLeftToShow(String lookup) {
        replies.put(LOOKUP, new Reply(200, lookup));

        OpenBaoStatus status = probe();

        assertThat(status.tokenAccepted()).isTrue();
        assertThat(status.tokenLeft()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "no json", "", "{\"sealed\":\"maybe\"}"})
    void anUnclearSealIsUnknownRatherThanOpen(String seal) {
        replies.put(SEAL, new Reply(200, seal));

        assertThat(probe().sealed()).isEmpty();
    }

    @Test
    void aCertificateInsideJsonIsReadToo() throws IOException {
        replies.put(ISSUER, new Reply(200,
                "{\"data\":{\"certificate\":\"" + pem().replace("\n", "\\n") + "\"}}"));

        assertThat(probe().issuer().orElseThrow().pem()).isEqualTo(pem());
    }

    @Test
    void onlyTheCertificateOfAnAnswerIsHandedOn() throws IOException {
        replies.put(ISSUER, new Reply(200, pem() + "something else"));

        assertThat(probe().issuer().orElseThrow().pem()).isEqualTo(pem());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{\"data\":{}}", "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"})
    void withoutAReadableIssuerTheRestIsStillThere(String issuer) {
        replies.put(ISSUER, new Reply(200, issuer));

        OpenBaoStatus status = probe();

        assertThat(status.issuer()).isEmpty();
        assertThat(status.tokenAccepted()).isTrue();
        assertThat(status.tokenLeft()).contains(Duration.ofHours(1));
    }

    @Test
    void aHalfSetUpOpenBaoHasNoIssuer() {
        replies.remove(ISSUER);

        assertThat(probe().issuer()).isEmpty();
        assertThat(probe().tokenAccepted()).isTrue();
    }

    @Test
    void aProductWithoutAnIssuerIsNotAskedForOne() {
        OpenBaoStatus status = new OpenBaoStatusProbe(openBao()).probe();

        assertThat(status.issuer()).isEmpty();
        assertThat(status.tokenAccepted()).isTrue();
        assertThat(asked).containsExactlyInAnyOrder(SEAL, LOOKUP);
    }

    @Test
    void anIssuerThatLeadsElsewhereIsRefused() {
        assertThatThrownBy(() -> new OpenBaoStatusProbe(openBao(), "../sys"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
