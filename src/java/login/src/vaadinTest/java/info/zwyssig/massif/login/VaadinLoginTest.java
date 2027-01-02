package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The same product as in the other tests, with Vaadin beside it. Vaadin keeps the signed-in person in one place for the
 * whole JVM, so only one product may run at a time.
 */
class VaadinLoginTest {

    private static FakeKeycloak keycloak;
    private static ConfigurableApplicationContext product;
    private final Browser browser = new Browser(Product.address(product));

    @BeforeAll
    static void start() {
        System.setProperty("vaadin.productionMode", "true");
        keycloak = new FakeKeycloak();
        product = Product.start(context -> context.registerBean(LoginSettings.class, () -> new LoginSettings(
                keycloak.realm(), "app", FakeKeycloak.SECRET, List.of("/public/**"))));
    }

    @AfterAll
    static void stop() {
        product.close();
        keycloak.close();
        System.clearProperty("vaadin.productionMode");
    }

    @Test
    void aPageStillLeadsToKeycloakAndBackToThatPage() {
        var page = browser.open("/page?a=1");

        assertThat(page.body()).isEqualTo("PERSON ada [operator]");
        assertThat(page.uri()).hasToString(Product.address(product) + "/page?a=1");
    }

    @Test
    void whatVaadinDoesNotKnowStaysClosed() {
        assertThat(browser.fetch("/page").statusCode()).isEqualTo(401);
        assertThat(browser.fetch("/anything/else").statusCode()).isEqualTo(401);
        assertThat(browser.open("/public/page").body()).isEqualTo("NOBODY  []");
    }

    @Test
    void vaadinItselfAnswersItsOwnRequestsWithoutASession() {
        assertThat(browser.post("/?v-r=uidl&v-uiId=0", "").statusCode()).isNotIn(401, 403);
    }

    @Test
    void vaadinsRequestsOfAPersonNeedNoTokenOfSpring() {
        browser.open("/page");

        assertThat(browser.post("/?v-r=uidl&v-uiId=0", "").statusCode()).isNotIn(401, 403);
        assertThat(browser.post("/change", "").statusCode()).isEqualTo(403);
    }

    @Test
    void signingOutStillReachesKeycloak() {
        var answer = browser.post("/logout", "");

        assertThat(URI.create(answer.headers().firstValue("Location").orElseThrow()).getPath())
                .isEqualTo("/realms/app/protocol/openid-connect/logout");
    }
}
