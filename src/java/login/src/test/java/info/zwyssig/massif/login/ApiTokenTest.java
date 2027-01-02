package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class ApiTokenTest {

    private static FakeKeycloak keycloak;
    private static ConfigurableApplicationContext product;
    private final Browser client = new Browser(Product.address(product));

    @BeforeAll
    static void start() {
        keycloak = new FakeKeycloak();
        product = Product.start(context -> {
            context.registerBean(LoginSettings.class, ApiTokenTest::login);
            context.registerBean(ApiSettings.class, ApiTokenTest::api);
        });
    }

    @AfterAll
    static void stop() {
        product.close();
        keycloak.close();
    }

    private static LoginSettings login() {
        return new LoginSettings(keycloak.realm(), "app", FakeKeycloak.SECRET, List.of());
    }

    private static ApiSettings api() {
        return new ApiSettings(List.of("/api/**"), keycloak.realm(), "product-api");
    }

    private static String token(Map<String, Object> claims) {
        var all = new HashMap<String, Object>(Map.of("typ", "Bearer", "realm_access", Map.of("roles", List.of("Operator"))));
        all.putAll(claims);
        return keycloak.token(all, "product-api");
    }

    private void refused(String token, CapturedOutput output) {
        HttpResponse<String> answer = client.call("GET", "/api/page", token);

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(answer.headers().map()).doesNotContainKey("location");
        assertThat(answer.headers().map().toString() + answer.body() + output).doesNotContain(token);
    }

    @Test
    void aPersonWithATokenForThisApiGetsInWithTheirRoles() {
        assertThat(client.call("GET", "/api/page", token(Map.of())).body()).isEqualTo("PERSON ada [operator]");
    }

    @Test
    void theApiKeepsNoSessionAndNeedsNoCsrfToken() {
        HttpResponse<String> answer = client.call("POST", "/api/change", token(Map.of()));

        assertThat(answer.body()).isEqualTo("changed by ada");
        assertThat(answer.headers().map()).doesNotContainKey("set-cookie");
    }

    @Test
    void aTokenForAnotherClientOfTheRealmIsRefused(CapturedOutput output) {
        refused(keycloak.token(Map.of(), "other-client"), output);
    }

    @Test
    void aTokenOfAnotherIssuerIsRefused(CapturedOutput output) {
        refused(token(Map.of("iss", "http://somebody-else/realms/app")), output);
        refused(token(Map.of("iss", keycloak.realm().backend())), output);
    }

    @Test
    void aTokenThatSomebodyElseSignedIsRefused(CapturedOutput output) {
        try (var other = new FakeKeycloak()) {
            other.statedIssuer = keycloak.statedIssuer;

            refused(other.token(Map.of(), "product-api"), output);
        }
    }

    @Test
    void anExpiredTokenIsRefusedAndSoIsOneThatIsNotValidYet(CapturedOutput output) {
        refused(token(Map.of("exp", Date.from(Instant.now().minusSeconds(120)))), output);
        refused(token(Map.of("nbf", Date.from(Instant.now().plusSeconds(120)))), output);
    }

    @Test
    void aTokenWithoutAnEndIsRefused(CapturedOutput output) {
        var claims = new HashMap<String, Object>();
        claims.put("exp", null);

        refused(token(claims), output);
    }

    @Test
    void anIdTokenIsNoKeyToTheApi(CapturedOutput output) {
        refused(token(Map.of("typ", "ID")), output);
    }

    @Test
    void whoBringsNothingGets401AndNoLoginPage() {
        HttpResponse<String> answer = client.open("/api/page");

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(client.visited).isEmpty();
    }

    @Test
    void aSessionOfTheBrowserDoesNotCountAtTheApi() {
        assertThat(client.open("/page").body()).isEqualTo("PERSON ada [operator]");

        assertThat(client.fetch("/api/page").statusCode()).isEqualTo(401);
    }

    @Test
    void aTokenOpensNothingButTheApi() {
        assertThat(client.call("GET", "/csrf", token(Map.of())).statusCode()).isEqualTo(302);
    }

    @Test
    void whoIsSignedInButNotAllowedGets403AndAMissingThingStays404() {
        assertThat(client.call("GET", "/api/forbidden", token(Map.of())).statusCode()).isEqualTo(403);
        assertThat(client.call("GET", "/api/missing", token(Map.of())).statusCode()).isEqualTo(404);
    }

    @Test
    void anApiWithoutATokenCheckIsClosedAlsoWhenTheBrowserLoginWorks() {
        try (var closed = Product.start(context -> {
            context.registerBean(LoginSettings.class, ApiTokenTest::login);
            context.registerBean(ApiSettings.class, () -> ApiSettings.withoutTokens(List.of("/api/**")));
        }); var unnamed = Product.start(context -> context.registerBean(LoginSettings.class, ApiTokenTest::login))) {
            for (var open : List.of(closed, unnamed)) {
                var caller = new Browser(Product.address(open));
                assertThat(caller.call("POST", "/api/change", token(Map.of())).statusCode()).isIn(401, 403);
                assertThat(caller.fetch("/api/page").statusCode()).isEqualTo(401);
            }
            var person = new Browser(Product.address(closed));
            assertThat(person.open("/page").statusCode()).isEqualTo(200);
            assertThat(person.fetch("/api/page").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void aProductWithAnApiAloneClosesEverythingElse() {
        try (var alone = Product.start(context -> context.registerBean(ApiSettings.class, ApiTokenTest::api))) {
            var caller = new Browser(Product.address(alone));

            assertThat(caller.call("GET", "/api/page", token(Map.of())).statusCode()).isEqualTo(200);
            assertThat(caller.call("GET", "/api/missing", token(Map.of())).statusCode()).isEqualTo(404);
            assertThat(caller.open("/page").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void openAndAnApiWithAProtectionAtOnceDoesNotStart() {
        assertThatThrownBy(() -> Product.start(context -> {
            context.registerBean(WithoutLogin.class, () -> new WithoutLogin());
            context.registerBean(ApiSettings.class, ApiTokenTest::api);
        }).close()).rootCause().hasMessageContaining("WithoutLogin").hasMessageContaining("ApiSettings");
    }

    @Test
    void halfOfTheSettingsIsRefusedByName() {
        List<String> paths = List.of("/api/**");

        assertThatThrownBy(() -> new ApiSettings(List.of(), keycloak.realm(), "a")).hasMessageContaining("paths");
        assertThatThrownBy(() -> new ApiSettings(paths, null, "a")).hasMessageContaining("realm");
        assertThatThrownBy(() -> new ApiSettings(paths, keycloak.realm(), " ")).hasMessageContaining("audience");
    }
}
