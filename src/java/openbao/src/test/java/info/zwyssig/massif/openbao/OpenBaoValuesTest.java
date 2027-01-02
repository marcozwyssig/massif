package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenBaoValuesTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @Test
    void thePrintedSettingsDoNotShowTheToken() {
        var settings = new OpenBaoSettings("http://openbao.example:8200/", "hidden-token", TIMEOUT);

        assertThat(settings.toString()).contains("http://openbao.example:8200").doesNotContain("hidden-token");
    }

    @Test
    void aTokenFromAFileLosesItsLineBreak() {
        assertThat(new OpenBaoSettings("http://openbao.example", "hidden-token\n", TIMEOUT).token())
                .isEqualTo("hidden-token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"hidden\ntoken", "hidden token", "hidden-tökén"})
    void aTokenThatCannotBeSentIsRefusedWithoutShowingIt(String token) {
        assertThatThrownBy(() -> new OpenBaoSettings("http://openbao.example", token, TIMEOUT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasNoCause()
                .hasMessageNotContaining("hidden");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "openbao.example:8200", "ftp://openbao.example", "http://user:hidden@openbao.example",
        "http://open bao/hidden", "http://openbao.example?token=hidden"})
    void anAddressThatIsNoPlainUrlIsRefusedWithoutShowingIt(String address) {
        assertThatThrownBy(() -> new OpenBaoSettings(address, "t", TIMEOUT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasNoCause()
                .hasMessageNotContaining("hidden");
    }

    @Test
    void aTimeoutOfZeroIsRefused() {
        assertThatThrownBy(() -> new OpenBaoSettings("http://openbao.example", "t", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPrintedSecretShowsTheNamesOfItsFieldsOnly() {
        var secret = new Secret(Map.of("user", "hidden-user", "password", "hidden-password"));

        assertThat(new Answer.Found<>(secret).toString()).contains("password", "user").doesNotContain("hidden");
    }

    @Test
    void aBlankFieldCountsAsNotThere() {
        var secret = new Secret(Map.of("password", " ", "user", "u"));

        assertThat(secret.field("password")).isEmpty();
        assertThat(secret.field("other")).isEmpty();
        assertThat(secret.field("user")).contains("u");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/app", "app/", "app//db", "../db", "app/../../sys", "."})
    void aPathThatLeadsElsewhereIsRefused(String path) {
        assertThatThrownBy(() -> new SecretLocation("secret", path)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void specialCharactersInAPathStayPartOfTheName() {
        assertThat(new SecretLocation("kv/team", "app/a b?c#d%2e").url("data"))
                .isEqualTo("kv/team/data/app/a%20b%3Fc%23d%252e");
    }
}
