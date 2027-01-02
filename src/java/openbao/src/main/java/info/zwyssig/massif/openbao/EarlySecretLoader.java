package info.zwyssig.massif.openbao;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Reads a secret from OpenBao before Spring makes any bean, and sets it as a property that wins over every other value.
 *
 * <p>No bean exists this early, so a product extends this class, reads its own property names in {@link #secret} and
 * registers its class in {@code META-INF/spring.factories} under
 * {@code org.springframework.boot.EnvironmentPostProcessor}. massif registers nothing itself.
 *
 * <p>Once a secret was asked for, the application starts with it or not at all. OpenBao not there, access refused or no
 * such secret can pass while a site is being set up, so those are waited for; an answer that waiting cannot mend ends the
 * start at once.
 */
public abstract class EarlySecretLoader implements EnvironmentPostProcessor, Ordered {

    private final Log log;

    /** Spring Boot hands over the factory; what is logged this early is printed once logging works. */
    protected EarlySecretLoader(DeferredLogFactory logs) {
        this.log = logs.getLog(getClass());
    }

    /** The secret to read, or empty to leave everything as it is. */
    protected abstract Optional<EarlySecret> secret(ConfigurableEnvironment environment);

    /** Last, so that the product's configuration files are already read. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        secret(environment).ifPresent(secret -> {
            set(environment, secret, read(secret));
            log.info(secret.property() + " comes from the secret " + secret.location() + " in OpenBao");
        });
    }

    private static String read(EarlySecret wanted) {
        var openBao = new OpenBao(wanted.openBao());
        long start = System.nanoTime();
        boolean said = false;
        while (true) {
            String reason;
            switch (openBao.read(wanted.location())) {
                case Answer.Found<Secret>(Secret secret) -> {
                    return secret.field(wanted.field()).orElseThrow(
                            () -> refusal(wanted, "it has no field '" + wanted.field() + "' with a value"));
                }
                case Answer.Unreadable<Secret>(String why) -> throw refusal(wanted, why);
                case Answer.Missing<Secret> missing -> reason = "no such secret";
                case Answer.Refused<Secret>(String why) -> reason = "access refused, " + why;
                case Answer.Unavailable<Secret>(String why) -> reason = "OpenBao is not available, " + why;
            }
            if (System.nanoTime() - start >= wanted.maxWait().toNanos()) {
                throw refusal(wanted, "gave up after " + wanted.maxWait() + ", last: " + reason);
            }
            if (!said) {
                // The log is printed only after this wait, which can last minutes.
                System.err.println("waiting up to " + wanted.maxWait() + " for the secret " + wanted.location()
                        + " in OpenBao (" + reason + ")");
                said = true;
            }
            try {
                Thread.sleep(wanted.pause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw refusal(wanted, "interrupted");
            }
        }
    }

    /**
     * Spring fills in placeholders in every property's value, so the start of one is escaped. Where Spring sees no
     * placeholder it would leave the escape in, and the plain value is right. Each is read back, because a changed
     * password must not get through.
     */
    private static void set(ConfigurableEnvironment environment, EarlySecret wanted, String value) {
        String source = "openbao:" + wanted.property();
        for (String written : List.of(value.replace("${", "\\${"), value)) {
            environment.getPropertySources().addFirst(new MapPropertySource(source, Map.of(wanted.property(), written)));
            if (arrives(environment, wanted.property(), value)) {
                return;
            }
        }
        environment.getPropertySources().remove(source);
        throw refusal(wanted, "Spring would change its value, because of '${' in it; choose another value");
    }

    private static boolean arrives(ConfigurableEnvironment environment, String property, String value) {
        try {
            return value.equals(environment.getProperty(property))
                    && value.equals(Binder.get(environment).bind(property, String.class).orElse(null));
        } catch (RuntimeException e) {
            return false; // the exception would quote the value
        }
    }

    private static IllegalStateException refusal(EarlySecret wanted, String reason) {
        return new IllegalStateException("not starting without the secret " + wanted.location() + " from OpenBao for "
                + wanted.property() + ": " + reason);
    }
}
