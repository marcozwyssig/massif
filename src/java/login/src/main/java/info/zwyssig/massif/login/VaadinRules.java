package info.zwyssig.massif.login;

import com.vaadin.flow.spring.security.UidlRedirectStrategy;
import com.vaadin.flow.spring.security.VaadinSecurityConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;

/** What Vaadin adds to the rules. Only loaded in a product that has Vaadin. */
final class VaadinRules {

    private VaadinRules() {
    }

    /**
     * Vaadin lets its own requests through and answers them itself, protects its views and endpoints, and asks for a
     * sign-in everywhere else. It does that last, so the rules of massif must not name "any request" themselves.
     */
    static void addTo(HttpSecurity http, String signIn, LogoutSuccessHandler signOut) {
        http.with(VaadinSecurityConfigurer.vaadin(), vaadin -> vaadin
                .oauth2LoginPage(signIn)
                .logoutSuccessHandler(signOut)
                // Vaadin would refuse a path that is not its own to everybody, also to who has signed in.
                .anyRequest(AuthorizeHttpRequestsConfigurer.AuthorizedUrl::authenticated)
                .enableRequestCacheConfiguration(false));
    }

    /** Leaves the page also when the sign-out comes from a view instead of a form. */
    static RedirectStrategy redirects() {
        return new UidlRedirectStrategy();
    }
}
