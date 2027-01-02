package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class BrowserLoginTest {

    private FakeKeycloak keycloak;
    private ConfigurableApplicationContext product;
    private Browser browser;

    @BeforeEach
    void start() {
        keycloak = new FakeKeycloak();
        product = Product.start(context -> context.registerBean(LoginSettings.class, () -> new LoginSettings(
                keycloak.realm(), "app", FakeKeycloak.SECRET, List.of("/public/**"))));
        browser = new Browser(Product.address(product));
    }

    @AfterEach
    void stop(CapturedOutput output) {
        product.close();
        keycloak.close();
        assertThat(output.toString()).doesNotContain(FakeKeycloak.SECRET).doesNotContain("hidden-refresh-token");
        keycloak.tokens.forEach(token -> assertThat(output.toString()).doesNotContain(token));
        assertThat(keycloak.wrongAddress).as("called under the name meant for the other side").isEmpty();
    }

    @Test
    void aPageLeadsToKeycloakAndBackToThatPage() {
        HttpResponse<String> page = browser.open("/page?a=1&b=x%20y");

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).isEqualTo("PERSON ada [operator]");
        assertThat(page.uri()).hasToString(Product.address(product) + "/page?a=1&b=x%20y");
        Map<String, String> asked = FakeKeycloak.form(keycloak.lastLogin);
        assertThat(asked).containsEntry("client_id", "app").containsEntry("code_challenge_method", "S256")
                .containsKeys("state", "nonce", "code_challenge");
    }

    @Test
    void theSessionLastsWithoutAskingKeycloakAgain() {
        browser.open("/page");
        browser.open("/page");

        assertThat(keycloak.grants).containsExactly("authorization_code");
    }

    @Test
    void aScriptWithoutASessionGets401InsteadOfALoginPage() {
        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
    }

    @Test
    void aPublicPathIsOpen() {
        assertThat(browser.open("/public/page").body()).isEqualTo("NOBODY  []");
    }

    @Test
    void whatAHandlerSaysIsNotTurnedIntoForbidden() {
        assertThat(browser.fetch("/public/missing").statusCode()).isEqualTo(404);
        browser.open("/page");
        assertThat(browser.fetch("/missing").statusCode()).isEqualTo(404);
    }

    @Test
    void signingOutEndsTheSessionHereAndInKeycloak() {
        browser.open("/page");

        HttpResponse<String> answer = browser.post("/logout", browser.fetch("/csrf").body());

        URI next = URI.create(answer.headers().firstValue("Location").orElseThrow());
        assertThat(next.toString()).startsWith(keycloak.realm().issuer() + "/protocol/openid-connect/logout?");
        assertThat(FakeKeycloak.form(next.getRawQuery())).containsEntry("client_id", "app")
                .containsEntry("post_logout_redirect_uri", Product.address(product) + "/")
                .containsEntry("id_token_hint", keycloak.tokens.get(1));
        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
    }

    @Test
    void signingOutReachesKeycloakAlsoWhenTheSessionIsGone() {
        HttpResponse<String> answer = browser.post("/logout", "");

        URI next = URI.create(answer.headers().firstValue("Location").orElseThrow());
        assertThat(next.toString()).startsWith(keycloak.realm().issuer() + "/protocol/openid-connect/logout?");
        assertThat(FakeKeycloak.form(next.getRawQuery())).containsEntry("client_id", "app")
                .doesNotContainKey("id_token_hint");
    }

    @Test
    void anotherSiteCanNeitherSignAPersonOutNorChangeAnything() {
        browser.open("/page");

        assertThat(browser.post("/logout", "").statusCode()).isEqualTo(403);
        assertThat(browser.post("/change", "").statusCode()).isEqualTo(403);
        assertThat(browser.fetch("/page").statusCode()).isEqualTo(200);
        assertThat(browser.post("/change", browser.fetch("/csrf").body()).body()).isEqualTo("changed by ada");
    }

    /** A token is renewed 10 seconds before its end. */
    private void signInUntilTheTokenExpires() throws InterruptedException {
        keycloak.accessTokenSeconds = 11;
        browser.open("/page");
        assertThat(keycloak.grants).containsExactly("authorization_code");
        Thread.sleep(1100);
    }

    @Test
    void anExpiredTokenIsRenewedUnnoticedAndBringsTheRolesOfToday() throws Exception {
        signInUntilTheTokenExpires();
        keycloak.accessTokenSeconds = 300;
        keycloak.roles = List.of("viewer");

        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada [viewer]");
        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada [viewer]");
        assertThat(keycloak.grants).containsExactly("authorization_code", "refresh_token");
    }

    @Test
    void requestsAtTheSameTimeRenewTheTokenOnce() throws Exception {
        signInUntilTheTokenExpires();
        keycloak.accessTokenSeconds = 300;

        try (var threads = Executors.newFixedThreadPool(8)) {
            List<Callable<Integer>> requests =
                    java.util.Collections.nCopies(8, () -> browser.fetch("/page").statusCode());
            for (var answer : threads.invokeAll(requests)) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }

        assertThat(keycloak.grants).containsExactly("authorization_code", "refresh_token");
    }

    @Test
    void whenKeycloakRefusesToRenewThePersonSignsInAgain() throws Exception {
        signInUntilTheTokenExpires();
        keycloak.refreshStatus = 400;

        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
        keycloak.accessTokenSeconds = 300;
        assertThat(browser.open("/page").body()).isEqualTo("PERSON ada [operator]");
        assertThat(keycloak.grants).containsExactly("authorization_code", "refresh_token", "authorization_code");
    }

    @Test
    void whoLostEveryRoleHasNoneAfterTheRenewal() throws Exception {
        keycloak.rolesInTheIdToken = List.of("operator");
        signInUntilTheTokenExpires();
        keycloak.roles = List.of();
        keycloak.rolesInTheIdToken = List.of();

        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada []");
    }

    @Test
    void rolesThatAreOnlyInTheIdTokenStayAfterTheRenewalAsTheyAreNow() throws Exception {
        keycloak.roles = List.of();
        keycloak.rolesInTheIdToken = List.of("operator");
        signInUntilTheTokenExpires();
        keycloak.rolesInTheIdToken = List.of("viewer");

        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada [viewer]");
    }

    @Test
    void anyOtherRefusalOfKeycloakEndsTheSessionToo() throws Exception {
        signInUntilTheTokenExpires();
        keycloak.refreshStatus = 401;
        keycloak.refusal = "invalid_client";

        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
    }

    @Test
    void withoutKeycloakASessionGoesOnForAnHourAtMost() {
        Instant end = Instant.parse("2027-01-01T10:00:00Z");

        assertThat(SessionRenewal.mayGoOn(end, end.plusSeconds(3599))).isTrue();
        assertThat(SessionRenewal.mayGoOn(end, end.plusSeconds(3601))).isFalse();
    }

    @Test
    void whenKeycloakIsDownThePersonGoesOnWorkingAndIsNotAskedForAtEveryRequest(CapturedOutput output) throws Exception {
        signInUntilTheTokenExpires();
        keycloak.refreshStatus = 503;

        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada [operator]");
        assertThat(browser.fetch("/page").body()).isEqualTo("PERSON ada [operator]");
        assertThat(keycloak.grants).containsExactly("authorization_code", "refresh_token");
        assertThat(output.toString()).contains("could not renew");
    }

    @Test
    void aTokenOfAnotherIssuerIsRefusedWithoutGoingRoundInCircles(CapturedOutput output) {
        keycloak.statedIssuer = "http://somebody-else/realms/app";

        assertThat(browser.open("/page").statusCode()).isEqualTo(401);
        assertThat(keycloak.grants).hasSize(1);
        assertThat(output.toString()).contains("sign-in failed");
        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
    }

    @Test
    void aKeycloakThatHangsDoesNotHoldTheSignInForever() {
        keycloak.keysAfterSeconds = 8;

        assertThat(browser.open("/page").statusCode()).isEqualTo(401);
    }

    @Test
    void aReturnThatNobodyAskedForIsRefused() {
        assertThat(browser.open("/login/oauth2/code/keycloak?code=c1&state=made-up").statusCode()).isEqualTo(401);
        assertThat(keycloak.grants).isEmpty();
    }

    @Test
    void withoutSettingsTheProductDoesNotStart() {
        assertThatThrownBy(() -> Product.start(context -> { }).close())
                .rootCause().hasMessageContaining("LoginSettings").hasMessageContaining("WithoutLogin");
    }

    @Test
    void openIsOnlyWhoSaysSoAndItIsLogged(CapturedOutput output) {
        try (var open = Product.start(context -> context.registerBean(WithoutLogin.class, () -> new WithoutLogin()))) {
            var visitor = new Browser(Product.address(open));

            assertThat(visitor.open("/page").body()).isEqualTo("NOBODY  []");
            assertThat(visitor.post("/change", "").statusCode()).isEqualTo(200);
            assertThat(output.toString()).contains("runs without a login");
        }
    }

    @Test
    void openAndClosedAtOnceDoesNotStart() {
        assertThatThrownBy(() -> Product.start(context -> {
            context.registerBean(WithoutLogin.class, () -> new WithoutLogin());
            context.registerBean(LoginSettings.class,
                    () -> new LoginSettings(keycloak.realm(), "app", FakeKeycloak.SECRET, List.of()));
        }).close()).rootCause().hasMessageContaining("WithoutLogin");
    }

    @Test
    void halfOfTheSettingsIsRefusedByName() {
        KeycloakRealm realm = keycloak.realm();

        assertThatThrownBy(() -> new LoginSettings(null, "app", "s", List.of())).hasMessageContaining("realm");
        assertThatThrownBy(() -> new LoginSettings(realm, " ", "s", List.of())).hasMessageContaining("client id");
        assertThatThrownBy(() -> new LoginSettings(realm, "app", "", List.of())).hasMessageContaining("client secret");
        assertThatThrownBy(() -> new KeycloakRealm("http://localhost/auth")).hasMessageContaining("issuer");
        assertThatThrownBy(() -> new KeycloakRealm(realm.issuer(), null)).hasMessageContaining("backend");
        assertThat(new LoginSettings(realm, "app", FakeKeycloak.SECRET, List.of()).toString())
                .doesNotContain(FakeKeycloak.SECRET);
    }
}
