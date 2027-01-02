package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.boot.support.EnvironmentPostProcessorsFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import tools.jackson.databind.json.JsonMapper;

/** Starts a whole Spring Boot application with a loader registered as a product does it, in spring.factories. */
@ExtendWith(OutputCaptureExtension.class)
class EarlySecretLoaderTest {

    private static final String PROPERTY = "spring.datasource.password";
    private static final String VALUE = "hidden-password";

    /** What a product writes: its own property names, and when it wants the secret at all. */
    static class ProductLoader extends EarlySecretLoader {

        ProductLoader(DeferredLogFactory logs) {
            super(logs);
        }

        @Override
        protected Optional<EarlySecret> secret(ConfigurableEnvironment environment) {
            if (!environment.getProperty("product.vault.enabled", Boolean.class, false)) {
                return Optional.empty();
            }
            return Optional.of(new EarlySecret(PROPERTY,
                    new OpenBaoSettings(environment.getRequiredProperty("product.vault.address"), "hidden-token",
                            Duration.ofSeconds(5)),
                    new SecretLocation("secret", "product/db"), "password",
                    environment.getRequiredProperty("product.vault.wait", Duration.class), Duration.ofMillis(10)));
        }
    }

    @Configuration
    static class Product {
    }

    private record Reply(int status, String body) {
    }

    private final AtomicInteger asked = new AtomicInteger();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static Reply found(String password) {
        return new Reply(200, "{\"data\":{\"data\":{\"password\":"
                + JsonMapper.builder().build().writeValueAsString(password) + "}}}");
    }

    /** Starts the product against an OpenBao that gives these replies one after the other, and the last one for ever. */
    private ConfigurableApplicationContext start(String wait, Reply... replies) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/secret/data/product/db", exchange -> {
            Reply reply = replies[Math.min(asked.getAndIncrement(), replies.length - 1)];
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return run("--product.vault.enabled=true", "--product.vault.wait=" + wait,
                "--product.vault.address=http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static ConfigurableApplicationContext run(String... arguments) {
        var application = new SpringApplication(Product.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        String[] all = java.util.Arrays.copyOf(arguments, arguments.length + 1);
        all[arguments.length] = "--" + PROPERTY + "=from-the-operator";
        return application.run(all);
    }

    @Test
    void theSecretWinsOverEveryOtherValueAndIsNotLogged(CapturedOutput output) throws IOException {
        try (var context = start("5s", found(VALUE))) {
            assertThat(context.getEnvironment().getProperty(PROPERTY)).isEqualTo(VALUE);
            assertThat(output.toString()).contains(PROPERTY).contains("secret/product/db")
                    .doesNotContain(VALUE).doesNotContain("hidden-token");
        }
    }

    @Test
    void aProductThatDoesNotAskForItKeepsItsValue() {
        try (var context = run()) {
            assertThat(context.getEnvironment().getProperty(PROPERTY)).isEqualTo("from-the-operator");
        }
    }

    @Test
    void theLibraryAloneRegistersNothingWithSpring() {
        var registered = EnvironmentPostProcessorsFactory.fromSpringFactories(getClass().getClassLoader())
                .getEnvironmentPostProcessors(new DeferredLogs(), new DefaultBootstrapContext());

        assertThat(registered).filteredOn(EarlySecretLoader.class::isInstance)
                .singleElement().isInstanceOf(ProductLoader.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 503})
    void aSecretThatIsNotReadyYetIsAwaitedAndTheWaitIsSaidOnce(int status, CapturedOutput output) throws IOException {
        try (var context = start("5s", new Reply(status, ""), new Reply(status, ""), found(VALUE))) {
            assertThat(context.getEnvironment().getProperty(PROPERTY)).isEqualTo(VALUE);
            assertThat(asked).hasValue(3);
            assertThat(output.getErr().lines().filter(line -> line.contains("waiting up to"))).singleElement()
                    .asString().contains("secret/product/db");
            assertThat(output.toString()).doesNotContain(VALUE);
        }
    }

    @Test
    void afterTheWaitTheApplicationDoesNotStart() {
        assertThatThrownBy(() -> start("200ms", new Reply(403, "")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret/product/db").hasMessageContaining("HTTP 403");
        assertThat(asked.get()).isGreaterThan(1);
    }

    @Test
    void anOpenBaoThatIsNotThereEndsTheStartAfterTheWait() {
        assertThatThrownBy(() -> run("--product.vault.enabled=true", "--product.vault.wait=100ms",
                "--product.vault.address=http://127.0.0.1:1"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("secret/product/db");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"data\":{\"data\":{\"user\":\"hidden-password\"}}}",
        "{\"data\":{\"data\":{\"password\":\"\"}}}", "{\"data\":{\"data\":{\"password\":null}}}",
        "hidden-password", ""})
    void aSecretThatWaitingCannotMendEndsTheStartAtOnce(String body, CapturedOutput output) {
        assertThatThrownBy(() -> start("1m", new Reply(200, body)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret/product/db").hasMessageNotContaining(VALUE);
        assertThat(asked).hasValue(1);
        assertThat(output.toString()).doesNotContain(VALUE);
    }

    /** Spring fills in placeholders in a property's value, which would change such a password. */
    @ParameterizedTest
    @ValueSource(strings = {"a${user.home}b", "a${unknown}b", "${", "a${b:c}", "#{1+1}", "back\\slash", "$$}{", " blanks "})
    void aPasswordThatLooksLikeAPlaceholderArrivesUnchanged(String password) throws IOException {
        try (var context = start("5s", found(password))) {
            var environment = context.getEnvironment();
            assertThat(environment.getProperty(PROPERTY)).isEqualTo(password);
            assertThat(Binder.get(environment).bind(PROPERTY, String.class).get()).isEqualTo(password);
        }
    }

    /** Spring has no way to write these, so a wrong password must not get through. */
    @ParameterizedTest
    @ValueSource(strings = {"hidden\\${user.home}", "hidden\\\\${x}"})
    void aPasswordThatSpringWouldChangeArrivesUnchangedOrEndsTheStartWithoutShowingIt(String password) {
        try (var context = start("5s", found(password))) {
            assertThat(context.getEnvironment().getProperty(PROPERTY)).isEqualTo(password);
        } catch (IllegalStateException | IOException e) {
            assertThat(e).hasMessageContaining("secret/product/db").hasNoCause();
            assertThat(e.getMessage()).doesNotContain("hidden");
        }
    }

    @Test
    void theDefaultsAreFifteenMinutesAndOneSecond() {
        var secret = new EarlySecret(PROPERTY, new OpenBaoSettings("http://openbao.example", "t", Duration.ofSeconds(5)),
                new SecretLocation("secret", "product/db"), "password");

        assertThat(List.of(secret.maxWait(), secret.pause())).containsExactly(Duration.ofMinutes(15), Duration.ofSeconds(1));
    }
}
