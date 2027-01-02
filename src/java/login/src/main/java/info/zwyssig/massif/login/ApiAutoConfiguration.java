package info.zwyssig.massif.login;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.preauth.x509.X509AuthenticationFilter;
import org.springframework.web.client.RestTemplate;

/**
 * Protects the API that a product names with {@link ApiSettings}, and the paths for machines that it names with
 * {@link MachineSettings}. It comes before the login of the browser, so a request
 * without a proof gets 401 and never a login page.
 */
@AutoConfiguration(before = BrowserLoginAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Conditional(ApiAutoConfiguration.Named.class)
public class ApiAutoConfiguration {

    /** Before the browser login, and after any rules of the product itself. */
    private static final int ORDER = Ordered.LOWEST_PRECEDENCE - 10;

    @Bean
    @Order(ORDER)
    SecurityFilterChain massifApi(HttpSecurity http, ObjectProvider<ApiSettings> api,
            ObjectProvider<MachineSettings> machines, SignInReports reports) {
        Optional<ApiSettings> settings = Optional.ofNullable(api.getIfAvailable());
        Optional<MachineSettings> machine = Optional.ofNullable(machines.getIfAvailable());
        String[] forMachines = machine.map(MachineSettings::paths).orElse(List.of()).toArray(String[]::new);
        http.securityMatcher(Stream.concat(settings.stream().flatMap(named -> named.paths().stream()),
                        Stream.of(forMachines)).toArray(String[]::new))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                // No session counts here, a browser adds no token by itself, and its certificate does not count.
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(paths -> paths
                        .requestMatchers(forMachines).access((caller, request) ->
                                new AuthorizationDecision(MachineFilter.isMachine(caller.get())))
                        .anyRequest().authenticated())
                .exceptionHandling(refused -> refused
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        machine.ifPresent(named ->
                http.addFilterAt(new MachineFilter(named.trust(), reports), X509AuthenticationFilter.class));
        settings.flatMap(ApiSettings::tokens).ifPresent(tokens -> http.oauth2ResourceServer(check -> check.jwt(jwt -> jwt
                .decoder(decoder(tokens, reports))
                .jwtAuthenticationConverter(new KeycloakTokenConverter()))));
        return http.build();
    }

    /** The product names an API, paths for machines, or both. */
    static final class Named extends AnyNestedCondition {

        Named() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBean(ApiSettings.class)
        static final class Api {
        }

        @ConditionalOnBean(MachineSettings.class)
        static final class Machines {
        }
    }

    private static JwtDecoder decoder(ApiSettings.Tokens tokens, SignInReports reports) {
        var times = new JwtTimestampValidator(Duration.ofSeconds(30));
        times.setAllowEmptyExpiryClaim(false);
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(tokens.realm().forBackend("certs"))
                .restOperations(new RestTemplate(KeycloakClient.requests()))
                .build();
        var checks = new DelegatingOAuth2TokenValidator<>(List.of(
                times,
                new JwtIssuerValidator(tokens.realm().issuer()),
                new JwtAudienceValidator(tokens.audience()),
                // Keycloak signs ID tokens with the same key. They tell a client who signed in and open nothing.
                new JwtClaimValidator<Object>("typ", type -> type == null || "Bearer".equals(type))));
        // The signature is right when this is asked, so the name in the token is certain, also if the token is refused.
        decoder.setJwtValidator(token -> {
            OAuth2TokenValidatorResult result = checks.validate(token);
            reports.token(token.getTokenValue(), Optional.ofNullable(SecurityContextCaller.name(token)),
                    result.hasErrors() ? Optional.of(reasons(result)) : Optional.empty());
            return result;
        });
        return token -> {
            try {
                return decoder.decode(token);
            } catch (JwtValidationException e) {
                throw e; // reported above
            } catch (BadJwtException e) {
                reports.token(token, Optional.empty(), Optional.of("not a token signed by the realm"));
                throw e;
            } catch (JwtException e) {
                reports.token(token, Optional.empty(), Optional.of("the keys of the realm could not be read"));
                throw e;
            }
        };
    }

    private static String reasons(OAuth2TokenValidatorResult result) {
        return result.getErrors().stream().map(OAuth2Error::getDescription).filter(Objects::nonNull)
                .collect(Collectors.joining("; "));
    }
}
