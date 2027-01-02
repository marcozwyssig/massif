package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import info.zwyssig.massif.login.Caller.Kind;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

/** Each way in goes through the classes of Spring Security that it takes in a running application. */
@ExtendWith(OutputCaptureExtension.class)
class CurrentCallerTest {

    private static final Instant NOW = Instant.now();
    private static final Map<String, Object> ROLES =
            Map.of("roles", List.of("Operator", "auditor", "offline_access", "uma_authorization", "default-roles-site"));

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Caller caller(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
        var answer = new Caller[1];
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(LoginAutoConfiguration.class))
                .run(context -> answer[0] = context.getBean(CurrentCaller.class).current());
        return answer[0];
    }

    private static Authentication token(Map<String, Object> claims) {
        var all = new HashMap<String, Object>(claims);
        all.put("sub", "id-1");
        return new KeycloakTokenConverter().convert(
                new Jwt("raw-token", NOW, NOW.plusSeconds(60), Map.of("alg", "RS256"), all));
    }

    private static String signed(Map<String, Object> claims) throws Exception {
        var set = new JWTClaimsSet.Builder().subject("id-1");
        claims.forEach(set::claim);
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), set.build());
        jwt.sign(new MACSigner("a-key-for-this-test-that-is-long-enough"));
        return jwt.serialize();
    }

    /** What Spring Security does after the browser came back from Keycloak with the two tokens. */
    private static Authentication browser(String accessToken, Map<String, Object> idClaims) {
        var keycloak = ClientRegistration.withRegistrationId("keycloak").clientId("app")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/back").authorizationUri("http://keycloak/auth").tokenUri("http://keycloak/token")
                .build();
        var id = new HashMap<String, Object>(idClaims);
        id.put("sub", "id-1");
        var user = new KeycloakUserService().loadUser(new OidcUserRequest(keycloak,
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, accessToken, NOW, NOW.plusSeconds(60)),
                new OidcIdToken("raw-id-token", NOW, NOW.plusSeconds(60), id)));
        return new OAuth2AuthenticationToken(user, user.getAuthorities(), "keycloak");
    }

    @Test
    void aPersonWithATokenHasANameAndTheRolesOfTheRealm() {
        Caller caller = caller(token(Map.of("preferred_username", "ada", "realm_access", ROLES)));

        assertThat(caller).isEqualTo(new Caller(Kind.PERSON, "ada", Set.of("operator", "auditor")));
        assertThat(caller.signedIn()).isTrue();
    }

    @Test
    void aPersonInTheBrowserHasTheRolesOfTheAccessTokenWhereKeycloakPutsThem(CapturedOutput output) throws Exception {
        String access = signed(Map.of("realm_access", ROLES));

        Caller caller = caller(browser(access, Map.of("preferred_username", "ada")));

        assertThat(caller).isEqualTo(new Caller(Kind.PERSON, "ada", Set.of("operator", "auditor")));
        assertThat(output.toString()).doesNotContain("without a role");
    }

    @Test
    void rolesInTheIdTokenCountWhenTheAccessTokenCannotBeRead() {
        Caller caller = caller(browser("no-jwt", Map.of("preferred_username", "ada", "realm_access", ROLES)));

        assertThat(caller.roles()).containsExactlyInAnyOrder("operator", "auditor");
    }

    @Test
    void anAccessTokenWithoutRolesIsNotOverruledByTheIdToken() throws Exception {
        String access = signed(Map.of("realm_access", Map.of("roles", List.of())));

        assertThat(caller(browser(access, Map.of("preferred_username", "ada", "realm_access", ROLES))).roles()).isEmpty();
    }

    @Test
    void aPersonWithoutARoleIsSignedInAndSaidSoWithoutTheToken(CapturedOutput output) throws Exception {
        String access = signed(Map.of("realm_access", Map.of("roles", List.of("offline_access"))));

        Caller caller = caller(browser(access, Map.of("preferred_username", "ada\nforged line")));

        assertThat(caller.kind()).isEqualTo(Kind.PERSON);
        assertThat(caller.roles()).isEmpty();
        assertThat(output.toString()).contains("without a role").contains("ada")
                .doesNotContain("\nforged").doesNotContain(access).doesNotContain("raw-id-token");
    }

    @Test
    void withoutAUserNameTheIdOfTheAccountIsTheName() {
        assertThat(caller(token(Map.of())).name()).isEqualTo("id-1");
    }

    @Test
    void aMachineHasTheNameOfItsCertificateAndNoRole() {
        Caller caller = caller(new PreAuthenticatedAuthenticationToken("node-a", "certificate",
                List.of(new MachineAuthority(), new SimpleGrantedAuthority("ROLE_admin"))));

        assertThat(caller).isEqualTo(new Caller(Kind.MACHINE, "node-a", Set.of()));
    }

    @Test
    void aPersonWithARoleCalledMachineStaysAPerson() {
        Caller caller = caller(token(Map.of("preferred_username", "eve",
                "realm_access", Map.of("roles", List.of("machine", "MACHINE")))));

        assertThat(caller).isEqualTo(new Caller(Kind.PERSON, "eve", Set.of("machine")));
    }

    @Test
    void nobodyHasNoRole() {
        assertThat(caller(null)).isEqualTo(Caller.nobody());
        assertThat(caller(new AnonymousAuthenticationToken("key", "anonymousUser",
                List.of(new SimpleGrantedAuthority("ROLE_admin"))))).isEqualTo(Caller.nobody());
        assertThat(Caller.nobody().signedIn()).isFalse();
        assertThat(Caller.nobody().roles()).isEmpty();
    }

    @Test
    void aWayInThatMassifDoesNotKnowIsNobody() {
        assertThat(caller(UsernamePasswordAuthenticationToken.authenticated("mallory", "",
                List.of(new SimpleGrantedAuthority("ROLE_admin"))))).isEqualTo(Caller.nobody());
    }

    @Test
    void aTokenThatIsNotYetAcceptedIsNobody() {
        Authentication token = token(Map.of("preferred_username", "ada", "realm_access", ROLES));
        token.setAuthenticated(false);

        assertThat(caller(token)).isEqualTo(Caller.nobody());
    }

    @ParameterizedTest
    @ValueSource(strings = {"text", "list", "numbers"})
    void aClaimOfAnotherFormGivesNoRole(String form) {
        Object claim = switch (form) {
            case "text" -> "admin";
            case "list" -> List.of("admin");
            default -> Map.of("roles", List.of(1, Map.of("a", "b"), " "));
        };

        assertThat(caller(token(Map.of("preferred_username", "ada", "realm_access", claim))).roles()).isEmpty();
    }
}
