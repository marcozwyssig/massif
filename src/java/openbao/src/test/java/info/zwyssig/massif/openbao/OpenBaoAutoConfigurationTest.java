package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import info.zwyssig.massif.openbao.TokenRenewalSettings.NamedToken;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;

/** Starts a whole Spring Boot application, because the check runs when the application is ready. */
@ExtendWith(OutputCaptureExtension.class)
class OpenBaoAutoConfigurationTest {

    @Configuration
    @ImportAutoConfiguration(OpenBaoAutoConfiguration.class)
    static class Product {
    }

    private static ConfigurableApplicationContext start(ApplicationContextInitializer<GenericApplicationContext> beans) {
        var application = new SpringApplication(Product.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.addInitializers(beans);
        return application.run();
    }

    @Test
    void withoutSettingsTheApplicationStartsAndNothingConnects(CapturedOutput output) {
        try (var context = start(c -> { })) {
            assertThat(context.getBeansOfType(OpenBao.class)).isEmpty();
            assertThat(output.toString()).doesNotContain("OpenBao at");
        }
    }

    @Test
    void withSettingsTheProductGetsAClientAndTheTokenIsChecked(CapturedOutput output) {
        try (var server = FakeOpenBao.answering(200, "{}");
                var context = start(c -> c.registerBean(OpenBaoSettings.class, () -> server.settings()))) {
            assertThat(context.getBean(OpenBao.class)).isNotNull();
            assertThat(server.requests).containsExactly("GET /v1/auth/token/lookup-self");
            assertThat(output.toString()).contains("accepts the token").doesNotContain(FakeOpenBao.TOKEN);
        }
    }

    @Test
    void aRefusedTokenIsLoggedAndTheApplicationStarts(CapturedOutput output) {
        try (var server = FakeOpenBao.answering(403, "");
                var context = start(c -> c.registerBean(OpenBaoSettings.class, () -> server.settings()))) {
            assertThat(context.isRunning()).isTrue();
            assertThat(output.toString()).contains("refuses the token").doesNotContain(FakeOpenBao.TOKEN);
        }
    }

    @Test
    void anOpenBaoThatIsNotThereIsLoggedAndTheApplicationStarts(CapturedOutput output) {
        var server = FakeOpenBao.answering(200, "{}");
        OpenBaoSettings settings = server.settings();
        server.close();

        try (var context = start(c -> c.registerBean(OpenBaoSettings.class, () -> settings))) {
            assertThat(context.isRunning()).isTrue();
            assertThat(output.toString()).contains("is not available").doesNotContain(FakeOpenBao.TOKEN);
        }
    }

    @Test
    void aProductWithTwoTokensMakesItsOwnClientsAndBothAreChecked() {
        try (var server = FakeOpenBao.answering(200, "{}");
                var context = start(c -> {
                    c.registerBean("one", OpenBao.class, () -> new OpenBao(server.settings()));
                    c.registerBean("two", OpenBao.class, () -> new OpenBao(server.settings()));
                })) {
            assertThat(context.getBeansOfType(OpenBao.class)).containsOnlyKeys("one", "two");
            assertThat(server.requests).hasSize(2);
        }
    }

    @Test
    void theProductsTokensAreRenewedInTheBackgroundUntilTheApplicationStops() {
        try (var server = FakeTokens.with(1, 100)) {
            var tokens = new TokenRenewalSettings(List.of(new NamedToken("one", server.openBao("a"))), 0.66,
                    Duration.ofMillis(50));
            var context = start(c -> c.registerBean(TokenRenewalSettings.class, () -> tokens));
            TokenRenewer renewer = context.getBean(TokenRenewer.class);
            await(() -> server.renewed.size() >= 2);

            context.close();

            assertThat(renewer.isRunning()).isFalse();
        }
    }

    @Test
    void withoutTokensNothingIsRenewed() {
        try (var context = start(c -> { })) {
            assertThat(context.getBeansOfType(TokenRenewer.class)).isEmpty();
        }
    }

    private static void await(BooleanSupplier condition) {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            while (!condition.getAsBoolean()) {
                Thread.sleep(10);
            }
        });
    }
}
