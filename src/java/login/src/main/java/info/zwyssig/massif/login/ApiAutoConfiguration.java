package info.zwyssig.massif.login;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.web.client.RestTemplate;

/**
 * Protects the API that a product names with {@link ApiSettings}. It comes before the login of the browser, so a request
 * without a proof gets 401 and never a login page.
 */
@AutoConfiguration(before = BrowserLoginAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(ApiSettings.class)
public class ApiAutoConfiguration {

    /** Before the browser login, and after any rules of the product itself. */
    private static final int ORDER = Ordered.LOWEST_PRECEDENCE - 10;

    @Bean
    @Order(ORDER)
    SecurityFilterChain massifApi(HttpSecurity http, ApiSettings settings) {
        http.securityMatcher(settings.paths().toArray(String[]::new))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                // A browser adds neither a token nor anything else by itself here, so another site has nothing to abuse.
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(paths -> paths.anyRequest().authenticated())
                .exceptionHandling(refused -> refused
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        settings.tokens().ifPresent(tokens -> http.oauth2ResourceServer(api -> api.jwt(jwt -> jwt
                .decoder(decoder(tokens))
                .jwtAuthenticationConverter(new KeycloakTokenConverter()))));
        return http.build();
    }

    private static JwtDecoder decoder(ApiSettings.Tokens tokens) {
        var times = new JwtTimestampValidator(Duration.ofSeconds(30));
        times.setAllowEmptyExpiryClaim(false);
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(tokens.realm().forBackend("certs"))
                .restOperations(new RestTemplate(KeycloakClient.requests()))
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(
                times,
                new JwtIssuerValidator(tokens.realm().issuer()),
                new JwtAudienceValidator(tokens.audience()),
                // Keycloak signs ID tokens with the same key. They tell a client who signed in and open nothing.
                new JwtClaimValidator<Object>("typ", type -> type == null || "Bearer".equals(type)))));
        return decoder;
    }
}
