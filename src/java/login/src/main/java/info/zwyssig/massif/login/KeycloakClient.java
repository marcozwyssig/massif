package info.zwyssig.massif.login;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

/** This application as a client of the realm. Spring itself would wait for an
 * answer to a token request without an end. */
final class KeycloakClient {

    static final String ID = "keycloak";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    final ClientRegistration registration;
    final OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> signIn;
    final OAuth2AccessTokenResponseClient<OAuth2RefreshTokenGrantRequest> renewal;

    KeycloakClient(LoginSettings settings) {
        KeycloakRealm realm = settings.realm();
        registration = ClientRegistration.withRegistrationId(ID)
                .clientId(settings.clientId())
                .clientSecret(settings.clientSecret())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope(List.of("openid", "profile"))
                .issuerUri(realm.issuer())
                .authorizationUri(realm.forBrowser("auth"))
                .tokenUri(realm.forBackend("token"))
                .jwkSetUri(realm.forBackend("certs"))
                .build();
        RestClient tokens = RestClient.builder().requestFactory(requests())
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build();
        var code = new RestClientAuthorizationCodeTokenResponseClient();
        code.setRestClient(tokens);
        signIn = code;
        var refresh = new RestClientRefreshTokenTokenResponseClient();
        refresh.setRestClient(tokens);
        renewal = refresh;
    }

    /** Calls to Keycloak that end after a while. */
    static ClientHttpRequestFactory requests() {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        requests.setReadTimeout(TIMEOUT);
        return requests;
    }
}
