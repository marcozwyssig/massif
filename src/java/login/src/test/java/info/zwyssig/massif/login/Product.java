package info.zwyssig.massif.login;

import java.util.Arrays;
import java.util.stream.Stream;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A product on a real server, with the auto-configuration a product gets. */
@Configuration
@EnableAutoConfiguration
class Product {

    @RestController
    static class Pages {

        private final CurrentCaller caller;

        Pages(CurrentCaller caller) {
            this.caller = caller;
        }

        @GetMapping({"/page", "/public/page", "/api/page", "/api/machines/page", "/internal/page"})
        String page() {
            Caller who = caller.current();
            return who.kind() + " " + who.name() + " " + who.roles();
        }

        @GetMapping({"/missing", "/public/missing", "/api/missing"})
        String missing() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        @GetMapping("/api/forbidden")
        String forbidden() {
            throw new AccessDeniedException("needs a role");
        }

        @GetMapping("/csrf")
        String csrf(CsrfToken token) {
            return token.getToken();
        }

        @PostMapping({"/change", "/api/change", "/api/machines/change"})
        String change() {
            return "changed by " + caller.current().name();
        }
    }

    static ConfigurableApplicationContext start(ApplicationContextInitializer<GenericApplicationContext> beans,
            String... settings) {
        var application = new SpringApplication(Product.class, Pages.class);
        application.addInitializers(beans);
        return application.run(Stream.concat(Stream.of("--server.port=0", "--spring.main.banner-mode=off"),
                Arrays.stream(settings)).toArray(String[]::new));
    }

    static String address(ConfigurableApplicationContext context) {
        return "http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port");
    }
}
