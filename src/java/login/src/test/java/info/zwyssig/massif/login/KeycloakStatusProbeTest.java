package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KeycloakStatusProbeTest {

    private static final String DISCOVERY = "/realms/app/.well-known/openid-configuration";
    private static final String CERTS = "/realms/app/protocol/openid-connect/certs";
    private static final String KEYS = "{\"keys\":[{\"kid\":\"k\",\"kty\":\"RSA\",\"use\":\"sig\",\"n\":\"AQAB\",\"e\":\"AQAB\"}]}";

    private HttpServer server;
    private KeycloakRealm realm;
    private KeycloakStatusProbe probe;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        realm = new KeycloakRealm("https://login.example/realms/app",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/app");
        probe = new KeycloakStatusProbe(realm, Duration.ofSeconds(1));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void answers(String path, int status, String body) {
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    private static String issuer(String issuer) {
        return "{\"issuer\":\"" + issuer + "\"}";
    }

    @Test
    void aRealmThatFitsIsReady() {
        answers(DISCOVERY, 200, issuer(realm.issuer()));
        answers(CERTS, 200, KEYS);

        assertThat(probe.probe()).isEqualTo(new KeycloakStatus(true, true, true, List.of()));
        assertThat(probe.probe().ready()).isTrue();
    }

    @Test
    void aKeycloakThatDoesNotAnswerIsSaidToBeSoWithItsAddress() {
        server.stop(0);

        KeycloakStatus status = probe.probe();

        assertThat(status.reachable()).isFalse();
        assertThat(status.ready()).isFalse();
        assertThat(status.problems()).singleElement().asString().contains("backend").contains(realm.backend());
    }

    @Test
    void aKeycloakThatHangsInTheMiddleOfItsAnswerEndsTheProbe() {
        server.createContext(DISCOVERY, exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
        });

        long before = System.nanoTime();
        KeycloakStatus status = probe.probe();

        assertThat(status.ready()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aMissingRealmIsNotMistakenForAKeycloakThatIsDown() {
        answers("/", 404, "{\"error\":\"Realm does not exist\"}");

        KeycloakStatus status = probe.probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.realmFound()).isFalse();
        assertThat(status.problems()).singleElement().asString().contains("realm").contains(realm.backend());
    }

    @Test
    void anIssuerThatDiffersIsNamedWithBothValues() {
        answers(DISCOVERY, 200, issuer("http://login.example/realms/app"));
        answers(CERTS, 200, KEYS);

        KeycloakStatus status = probe.probe();

        assertThat(status.realmFound()).isTrue();
        assertThat(status.keysReadable()).isTrue();
        assertThat(status.ready()).isFalse();
        assertThat(status.problems()).singleElement().asString().contains("issuer")
                .contains("http://login.example/realms/app").contains(realm.issuer());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"keys\":[]}", "{}", "not json", "{\"keys\":[{\"kid\":\"k\",\"kty\":\"RSA\",\"use\":\"enc\"}]}"})
    void keysThatCannotCheckASignatureAreNoKeys(String keys) {
        answers(DISCOVERY, 200, issuer(realm.issuer()));
        answers(CERTS, 200, keys);

        KeycloakStatus status = probe.probe();

        assertThat(status.realmFound()).isTrue();
        assertThat(status.keysReadable()).isFalse();
        assertThat(status.problems()).singleElement().asString().contains("keys");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>a proxy</html>", "[]", "{\"issuer\":5}", "null"})
    void somethingElseAtTheAddressIsNotARealm(String body) {
        answers("/", 200, body);

        KeycloakStatus status = probe.probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.realmFound()).isFalse();
        assertThat(status.ready()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 403, 500, 503})
    void anyOtherAnswerIsToldWithItsStatus(int code) {
        answers("/", code, "");

        KeycloakStatus status = probe.probe();

        assertThat(status.reachable()).isTrue();
        assertThat(status.ready()).isFalse();
        assertThat(status.problems()).singleElement().asString().contains(String.valueOf(code));
    }

    @Test
    void anInterruptedProbeEndsWithoutAnException() {
        Thread.currentThread().interrupt();

        KeycloakStatus status = probe.probe();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(status.ready()).isFalse();
    }
}
