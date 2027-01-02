package info.zwyssig.massif.login;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.ClassUtils;

/**
 * Protects every path of a web application: whoever has not signed in through Keycloak gets in nowhere but on the
 * product's public paths. A product says {@link LoginSettings}, {@link ApiSettings},
 * {@link MachineSettings} or several of them, or, to run open, {@link WithoutLogin}. With none of
 * them it does not start.
 *
 * <p>A product's own rules for some paths go into a {@link SecurityFilterChain} bean with a smaller order.
 */
@AutoConfiguration(beforeName = {
    "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
    "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
    "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSecurity
public class BrowserLoginAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(BrowserLoginAutoConfiguration.class);
    private static final String SIGN_IN = "/oauth2/authorization/" + KeycloakClient.ID;
    private static final boolean VAADIN = ClassUtils.isPresent(
            "com.vaadin.flow.spring.security.VaadinSecurityConfigurer", BrowserLoginAutoConfiguration.class.getClassLoader());

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    SecurityFilterChain massifBrowserLogin(HttpSecurity http, ObjectProvider<LoginSettings> login, ObjectProvider<ApiSettings> api,
            ObjectProvider<MachineSettings> machines, SignInReports reports,
            ObjectProvider<WithoutLogin> withoutLogin) {
        LoginSettings settings = login.getIfAvailable();
        boolean open = withoutLogin.getIfAvailable() != null;
        List<String> protections = Stream.of(settings, api.getIfAvailable(), machines.getIfAvailable())
                .filter(Objects::nonNull).map(found -> found.getClass().getSimpleName()).toList();
        if (open && !protections.isEmpty()) {
            throw new IllegalStateException("the application has a WithoutLogin bean and also "
                    + String.join(", ", protections) + "; only one of the two can be meant");
        }
        if (!open && protections.isEmpty()) {
            throw new IllegalStateException("nobody could sign in: the application has no LoginSettings bean. If it is"
                    + " meant to run open, it needs a WithoutLogin bean");
        }
        if (open) {
            return open(http);
        }
        return settings == null ? nothingButTheApi(http) : closed(http, settings, reports);
    }

    private static SecurityFilterChain nothingButTheApi(HttpSecurity http) {
        return http.authorizeHttpRequests(paths -> paths
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(refused -> refused
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .logout(logout -> logout.disable())
                .build();
    }

    private static SecurityFilterChain open(HttpSecurity http) {
        log.warn("this application runs without a login: everybody who reaches it may do everything");
        return http.authorizeHttpRequests(paths -> paths.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable())
                .logout(logout -> logout.disable())
                .build();
    }

    private static SecurityFilterChain closed(HttpSecurity http, LoginSettings settings, SignInReports reports) {
        var keycloak = new KeycloakClient(settings);
        var clients = new HttpSessionOAuth2AuthorizedClientRepository();
        var contexts = new HttpSessionSecurityContextRepository();
        var pages = new RememberedPage();
        pages.setRequestMatcher(BrowserLoginAutoConfiguration::isPage);
        pages.setMatchingRequestParameterName(null); // the address stays as the person typed it
        RequestMatcher signOutPath = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/logout");
        var signOut = new KeycloakSignOut(settings,
                VAADIN ? VaadinRules.redirects() : new DefaultRedirectStrategy());
        http.authorizeHttpRequests(paths -> paths
                // A handler's 404 is sent as a second dispatch to the error page, which carries no session.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(settings.publicPaths().toArray(String[]::new)).permitAll());
        if (VAADIN) {
            VaadinRules.addTo(http, SIGN_IN, signOut);
        } else {
            http.authorizeHttpRequests(paths -> paths.anyRequest().authenticated());
        }
        return http
                .securityContext(context -> context.securityContextRepository(contexts))
                .requestCache(cache -> cache.requestCache(pages))
                .exceptionHandling(refused -> refused
                        .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint(SIGN_IN),
                                BrowserLoginAutoConfiguration::isPage)
                        .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                AnyRequestMatcher.INSTANCE))
                .oauth2Login(oauth2 -> oauth2
                        .loginPage(SIGN_IN)
                        .clientRegistrationRepository(new InMemoryClientRegistrationRepository(keycloak.registration))
                        .authorizedClientRepository(clients)
                        .tokenEndpoint(token -> token.accessTokenResponseClient(keycloak.signIn))
                        .userInfoEndpoint(user -> user.oidcUserService(new KeycloakUserService()))
                        // Not back to the login: a failure that lasts would send the browser round in circles.
                        .failureHandler((request, response, failure) -> {
                            log.warn("a sign-in failed: {}", reason(failure));
                            reports.failedInTheBrowser(reason(failure));
                            response.sendError(HttpStatus.UNAUTHORIZED.value());
                        }))
                .logout(logout -> logout
                        .logoutRequestMatcher(signOutPath)
                        .logoutSuccessHandler(signOut))
                // Without a session there is nothing to protect, and the session in Keycloak may still be alive.
                .csrf(csrf -> csrf.ignoringRequestMatchers(new AndRequestMatcher(signOutPath,
                        request -> SecurityContextHolder.getContext().getAuthentication() == null)))
                .addFilterBefore(new SessionRenewal(keycloak, clients, contexts), AnonymousAuthenticationFilter.class)
                .build();
    }

    /**
     * The page to go back to. Spring would also replay its headers on the next request for the same address, and take a
     * script's request for a page. Only GET is remembered, so there is nothing to replay.
     */
    private static final class RememberedPage extends HttpSessionRequestCache {

        @Override
        public HttpServletRequest getMatchingRequest(HttpServletRequest request, HttpServletResponse response) {
            super.getMatchingRequest(request, response); // forgets the page once it is reached
            return null;
        }
    }

    /** A person opens a page, in contrast to a script in a page that fetches something. */
    private static boolean isPage(HttpServletRequest request) {
        String accepted = request.getHeader("Accept");
        return request.getMethod().equals("GET") && accepted != null && accepted.contains(MediaType.TEXT_HTML_VALUE);
    }

    /** The code alone: a description can come from the address the browser was sent to. */
    private static String reason(AuthenticationException failure) {
        String reason = failure instanceof OAuth2AuthenticationException oauth2 ? oauth2.getError().getErrorCode()
                : failure.getClass().getSimpleName();
        return reason.replaceAll("[^\\w.\\[\\] -]", "?");
    }
}
