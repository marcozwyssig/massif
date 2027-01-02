package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;

import info.zwyssig.massif.login.SignInAttempt.Way;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class SignInAttemptTest {

    private static final List<SignInAttempt> attempts = new CopyOnWriteArrayList<>();
    private static volatile boolean broken;
    @TempDir
    private static Path directory;
    private static Certificates certificates;
    private static FakeKeycloak keycloak;
    private static ConfigurableApplicationContext product;
    private static ConfigurableApplicationContext nodes;

    @BeforeAll
    static void start() throws Exception {
        keycloak = new FakeKeycloak();
        certificates = new Certificates(directory);
        product = Product.start(context -> {
            context.registerBean(LoginSettings.class,
                    () -> new LoginSettings(keycloak.realm(), "app", FakeKeycloak.SECRET, List.of()));
            context.registerBean(ApiSettings.class,
                    () -> new ApiSettings(List.of("/api/**"), keycloak.realm(), "product-api"));
            context.registerBean(SignInListener.class, () -> SignInAttemptTest::keep);
        });
        nodes = Product.start(context -> {
            context.registerBean(MachineSettings.class, () -> new MachineSettings(
                    chain -> !chain.getFirst().getSubjectX500Principal().getName().contains("stranger"),
                    List.of("/api/machines/**")));
            context.registerBean(SignInListener.class, () -> SignInAttemptTest::keep);
        }, certificates.serverSettings());
    }

    @AfterAll
    static void stop() {
        product.close();
        nodes.close();
        keycloak.close();
    }

    @BeforeEach
    void reset() {
        attempts.clear();
        broken = false;
        keycloak.statedIssuer = keycloak.realm().issuer();
    }

    private static void keep(SignInAttempt attempt) {
        if (broken) {
            throw new IllegalStateException("the store of the product is full");
        }
        attempts.add(attempt);
    }

    private static int call(String token) {
        return new Browser(Product.address(product)).call("GET", "/api/page", token).statusCode();
    }

    private static int machine(String certificate) throws Exception {
        try (HttpClient http = HttpClient.newBuilder().sslContext(certificates.client(certificate)).build()) {
            String address = Product.address(nodes).replace("http:", "https:") + "/api/machines/page";
            return http.send(HttpRequest.newBuilder(URI.create(address)).build(), HttpResponse.BodyHandlers.ofString())
                    .statusCode();
        }
    }

    private static void onlyOne(Way way, Optional<String> name, boolean succeeded) {
        assertThat(attempts).hasSize(1);
        SignInAttempt attempt = attempts.getFirst();
        assertThat(attempt.time()).isBetween(Instant.now().minus(Duration.ofMinutes(1)), Instant.now());
        assertThat(attempt.way()).isEqualTo(way);
        assertThat(attempt.name()).isEqualTo(name);
        assertThat(attempt.succeeded()).as(attempt.toString()).isEqualTo(succeeded);
    }

    @Test
    void aPersonInTheBrowserIsReportedOnceForTheWholeSession() {
        var browser = new Browser(Product.address(product));
        browser.open("/page");
        browser.open("/page");

        onlyOne(Way.BROWSER, Optional.of("ada"), true);
    }

    @Test
    void aFailedSignInInTheBrowserIsReportedWithTheReason() {
        keycloak.statedIssuer = "http://somebody-else/realms/app";
        new Browser(Product.address(product)).open("/page");

        onlyOne(Way.BROWSER, Optional.empty(), false);
        assertThat(attempts.getFirst().failure()).contains("invalid_id_token");
    }

    @Test
    void aTokenThatIsUsedAgainAndAgainIsReportedOnce() {
        String token = keycloak.token(Map.of("jti", "a"), "product-api");

        assertThat(List.of(call(token), call(token), call(token))).containsOnly(200);

        onlyOne(Way.TOKEN, Optional.of("ada"), true);
    }

    @Test
    void anotherTokenOfTheSamePersonIsAnotherSignIn() {
        call(keycloak.token(Map.of("jti", "b"), "product-api"));
        call(keycloak.token(Map.of("jti", "c"), "product-api"));

        assertThat(attempts).hasSize(2);
    }

    @Test
    void anExpiredTokenIsReportedWithItsNameAndTheReason() {
        String token = keycloak.token(Map.of("exp", Date.from(Instant.now().minusSeconds(120))), "product-api");

        assertThat(List.of(call(token), call(token))).containsOnly(401);

        onlyOne(Way.TOKEN, Optional.of("ada"), false);
        assertThat(attempts.getFirst().failure().orElseThrow()).contains("expired");
    }

    @Test
    void aTokenThatSomebodyElseSignedGivesNoNameAndIsNotHandedOver() {
        try (var other = new FakeKeycloak()) {
            other.statedIssuer = keycloak.statedIssuer;
            String token = other.token(Map.of(), "product-api");

            assertThat(call(token)).isEqualTo(401);

            onlyOne(Way.TOKEN, Optional.empty(), false);
            for (String part : token.split("\\.")) {
                assertThat(attempts.toString()).doesNotContain(part);
            }
        }
    }

    @Test
    void somethingThatIsNoTokenIsReportedWithoutQuotingIt() {
        assertThat(call("made-up-secret")).isEqualTo(401);

        onlyOne(Way.TOKEN, Optional.empty(), false);
        assertThat(attempts.toString()).doesNotContain("made-up-secret");
    }

    @Test
    void aMachineIsReportedOnceWithTheNameOfItsCertificate() throws Exception {
        assertThat(List.of(machine("node-a"), machine("node-a"))).containsOnly(200);

        onlyOne(Way.CERTIFICATE, Optional.of("node-a"), true);
    }

    @Test
    void aMachineThatTheProductRefusesIsReported() throws Exception {
        assertThat(machine("stranger")).isEqualTo(401);

        onlyOne(Way.CERTIFICATE, Optional.of("stranger"), false);
    }

    @Test
    void whoBringsNothingHasNotTriedToSignIn() {
        new Browser(Product.address(product)).fetch("/api/page");
        new Browser(Product.address(product)).fetch("/page");

        assertThat(attempts).isEmpty();
    }

    @Test
    void anErrorInTheProductStopsNobodyAndIsLoggedAndTheNextTryIsReported(CapturedOutput output) {
        broken = true;
        String token = keycloak.token(Map.of("jti", "d"), "product-api");

        assertThat(call(token)).isEqualTo(200);
        assertThat(new Browser(Product.address(product)).open("/page").statusCode()).isEqualTo(200);

        assertThat(output.toString()).contains("the store of the product is full");
        broken = false;
        call(token);
        onlyOne(Way.TOKEN, Optional.of("ada"), true);
    }

    @Test
    void whatWasReportedIsRememberedForAnHourAndNotWithoutALimit() {
        var seen = new SignInReports.Seen(2);
        Instant now = Instant.parse("2027-01-01T10:00:00Z");

        assertThat(seen.isNew("a", now)).isTrue();
        assertThat(seen.isNew("a", now.plusSeconds(3500))).isFalse();
        assertThat(seen.isNew("a", now.plusSeconds(3700))).isTrue();
        seen.isNew("b", now.plusSeconds(3701));
        seen.isNew("c", now.plusSeconds(3702));
        assertThat(seen.isNew("a", now.plusSeconds(3703))).isTrue();
    }
}
