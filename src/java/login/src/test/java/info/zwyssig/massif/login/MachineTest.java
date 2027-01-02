package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class MachineTest {

    private static final List<String> API = List.of("/api/**");
    private static final List<String> MACHINES = List.of("/api/machines/**", "/internal/**");

    @TempDir
    private static Path directory;
    private static Certificates certificates;
    private static FakeKeycloak keycloak;
    private static ConfigurableApplicationContext product;

    @BeforeAll
    static void start() throws Exception {
        certificates = new Certificates(directory);
        keycloak = new FakeKeycloak();
        product = Product.start(context -> {
            context.registerBean(LoginSettings.class,
                    () -> new LoginSettings(keycloak.realm(), "app", FakeKeycloak.SECRET, List.of()));
            context.registerBean(ApiSettings.class, () -> new ApiSettings(API, keycloak.realm(), "product-api"));
            context.registerBean(MachineSettings.class, () -> new MachineSettings(MachineTest::decide, MACHINES));
        }, certificates.serverSettings());
    }

    @AfterAll
    static void stop() {
        product.close();
        keycloak.close();
    }

    private static boolean decide(List<X509Certificate> chain) {
        if (chain.getFirst().getSubjectX500Principal().getName().contains("stranger")) {
            throw new IllegalStateException("the product cannot decide");
        }
        return true;
    }

    private static HttpResponse<String> send(ConfigurableApplicationContext to, String certificate, String method,
            String path, String... headers) throws Exception {
        try (HttpClient http = HttpClient.newBuilder().sslContext(certificates.client(certificate)).build()) {
            var request = HttpRequest.newBuilder(URI.create(Product.address(to).replace("http:", "https:") + path))
                    .method(method, HttpRequest.BodyPublishers.noBody());
            if (headers.length > 0) {
                request.headers(headers);
            }
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String token() {
        return "Bearer " + keycloak.token(Map.of("realm_access", Map.of("roles", List.of("machine"))), "product-api");
    }

    @Test
    void aTrustedMachineHasTheNameOfItsCertificateAndNoRole() throws Exception {
        assertThat(send(product, "node-a", "GET", "/api/machines/page").body()).isEqualTo("MACHINE node-a []");
        assertThat(send(product, "node-a", "GET", "/api/page").body()).isEqualTo("MACHINE node-a []");
    }

    @Test
    void aMachineCanChangeSomethingWithoutASessionOrACsrfToken() throws Exception {
        HttpResponse<String> answer = send(product, "node-a", "POST", "/api/machines/change");

        assertThat(answer.body()).isEqualTo("changed by node-a");
        assertThat(answer.headers().map()).doesNotContainKey("set-cookie");
    }

    @Test
    void aPathForMachinesIsProtectedAlsoOutsideTheApi() throws Exception {
        assertThat(send(product, "node-a", "GET", "/internal/page").body()).isEqualTo("MACHINE node-a []");
        assertThat(send(product, null, "GET", "/internal/page", "Accept", "text/html").statusCode()).isEqualTo(401);
        assertThat(send(product, null, "GET", "/internal/page", "Authorization", token()).statusCode()).isEqualTo(403);
    }

    @Test
    void aPersonIsRefusedOnAPathForMachinesWhateverTheirRoleIsCalled() throws Exception {
        assertThat(send(product, null, "GET", "/api/page", "Authorization", token()).body())
                .isEqualTo("PERSON ada [machine]");
        assertThat(send(product, null, "GET", "/api/machines/page", "Authorization", token()).statusCode()).isEqualTo(403);
    }

    @Test
    void aPersonOnAMachineStaysAPerson() throws Exception {
        assertThat(send(product, "node-a", "GET", "/api/page", "Authorization", token()).body())
                .isEqualTo("PERSON ada [machine]");
        assertThat(send(product, "node-a", "GET", "/api/machines/page", "Authorization", token()).statusCode())
                .isEqualTo(403);
    }

    @Test
    void aCertificateOfAnotherAuthorityOrAnExpiredOneIsRefusedByTheServer() {
        for (String refused : List.of("foreign", "node-a-expired")) {
            assertThatThrownBy(() -> send(product, refused, "GET", "/api/machines/page")).as(refused)
                    .isInstanceOf(IOException.class);
        }
    }

    @Test
    void whenTheProductCannotDecideTheMachineStaysOutAndItIsLogged(CapturedOutput output) throws Exception {
        assertThat(send(product, "stranger", "GET", "/api/machines/page").statusCode()).isEqualTo(401);
        assertThat(output.toString()).contains("stranger");
    }

    @Test
    void aCertificateWithoutAClearNameIsRefused() throws Exception {
        assertThat(send(product, "nameless", "GET", "/api/machines/page").statusCode()).isEqualTo(401);
        assertThat(send(product, "tricky", "GET", "/api/machines/page").body()).isEqualTo("MACHINE x,CN=node-a []");
    }

    @Test
    void whatTheRequestSaysAboutItsSenderDoesNotCount() throws Exception {
        String[] claims = {"X-Forwarded-Client-Cert", "CN=node-b", "X-Machine", "node-b"};

        assertThat(send(product, null, "GET", "/api/machines/page", claims).statusCode()).isEqualTo(401);
        assertThat(send(product, "node-a", "GET", "/api/machines/page", claims).body()).isEqualTo("MACHINE node-a []");
    }

    @Test
    void aCertificateInABrowserDoesNotCountSoNoOtherSiteCanUseIt() throws Exception {
        for (String[] browser : List.of(new String[] {"Origin", "https://another.example"},
                new String[] {"Sec-Fetch-Site", "cross-site"}, new String[] {"Sec-Fetch-Site", "none"})) {
            assertThat(send(product, "node-a", "POST", "/api/machines/change", browser).statusCode())
                    .as(browser[0]).isEqualTo(401);
        }
    }

    @Test
    void aBrowserWithoutACertificateReachesTheLoginOnTheSamePort() throws Exception {
        HttpResponse<String> answer = send(product, null, "GET", "/page", "Accept", "text/html");

        assertThat(answer.statusCode()).isEqualTo(302);
        assertThat(answer.headers().firstValue("Location").orElseThrow()).contains("/oauth2/authorization/keycloak");
    }

    @Test
    void aCertificateIsNoSignInForThePagesOfPeople() throws Exception {
        assertThat(send(product, "node-a", "GET", "/page").statusCode()).isEqualTo(401);
    }

    @Test
    void withoutADecisionOfTheProductNoMachineGetsIn() throws Exception {
        try (var undecided = Product.start(context -> context.registerBean(ApiSettings.class,
                () -> new ApiSettings(API, keycloak.realm(), "product-api")), certificates.serverSettings());
                var refusing = Product.start(context -> context.registerBean(MachineSettings.class,
                        () -> new MachineSettings(chain -> false, MACHINES)), certificates.serverSettings())) {
            assertThat(send(undecided, "node-a", "GET", "/api/page").statusCode()).isEqualTo(401);
            assertThat(send(refusing, "node-a", "GET", "/api/machines/page").statusCode()).isEqualTo(401);
            assertThat(send(refusing, "node-a", "GET", "/page").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void halfOfTheSettingsIsRefusedByName() {
        assertThatThrownBy(() -> new MachineSettings(null, MACHINES)).hasMessageContaining("trusted");
        assertThatThrownBy(() -> new MachineSettings(chain -> true, List.of())).hasMessageContaining("paths");
        assertThatThrownBy(() -> Product.start(context -> {
            context.registerBean(WithoutLogin.class, () -> new WithoutLogin());
            context.registerBean(MachineSettings.class, () -> new MachineSettings(chain -> true, MACHINES));
        }).close()).rootCause().hasMessageContaining("MachineSettings");
    }
}
