package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import info.zwyssig.massif.openbao.TokenRenewalSettings.NamedToken;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class TokenRenewerTest {

    private static TokenRenewer renewer(NamedToken... tokens) {
        return new TokenRenewer(new TokenRenewalSettings(List.of(tokens)));
    }

    @Test
    void theStatusTellsTheTimeLeftAndThePeriod() {
        try (var server = FakeTokens.with(123, 456)) {
            assertThat(server.openBao("a").tokenStatus()).isEqualTo(
                    new Answer.Found<>(new TokenStatus(Duration.ofSeconds(123), Duration.ofSeconds(456))));
        }
    }

    @Test
    void aStatusWithoutTimesCountsThemAsZero() {
        try (var server = FakeTokens.answering("{\"data\":{}}")) {
            assertThat(server.openBao("a").tokenStatus())
                    .isEqualTo(new Answer.Found<>(new TokenStatus(Duration.ZERO, Duration.ZERO)));
        }
    }

    @Test
    void aFreshTokenIsNotRenewed() {
        try (var server = FakeTokens.with(100, 100)) {
            renewer(new NamedToken("one", server.openBao("a"))).renewDue();

            assertThat(server.renewed).isEmpty();
        }
    }

    @Test
    void anAgedTokenIsRenewedOnce(CapturedOutput output) {
        try (var server = FakeTokens.with(1, 100)) {
            renewer(new NamedToken("one", server.openBao("hidden-token"))).renewDue();

            assertThat(server.renewed).containsExactly("hidden-token");
            assertThat(output.toString()).contains("one").contains("renewed").doesNotContain("hidden-token");
        }
    }

    @Test
    void aRefusedRenewalIsLoggedDoesNotStopTheOthersAndIsTriedAgain(CapturedOutput output) {
        try (var server = FakeTokens.with(1, 100)) {
            server.refusedToken = "hidden-token";
            TokenRenewer renewer = renewer(
                    new NamedToken("one", server.openBao("hidden-token")), new NamedToken("two", server.openBao("b")));

            renewer.renewDue();
            renewer.renewDue();

            assertThat(server.renewed).containsExactly("hidden-token", "b", "hidden-token", "b");
            assertThat(output.toString()).contains("one").contains("HTTP 403").doesNotContain("hidden-token");
        }
    }

    @Test
    void withoutAStatusNothingIsRenewedUntilTheNextCheck(CapturedOutput output) {
        try (var server = FakeTokens.with(1, 100)) {
            TokenRenewer renewer = renewer(new NamedToken("one", server.openBao("a")));
            server.lookupStatus = 503;
            renewer.renewDue();
            assertThat(server.renewed).isEmpty();
            assertThat(output.toString()).contains("one").contains("HTTP 503");

            server.lookupStatus = 200;
            renewer.renewDue();
            assertThat(server.renewed).containsExactly("a");
        }
    }

    @Test
    void theSameTokenIsRenewedOnceAndAnEmptyOneNotAtAll() {
        try (var server = FakeTokens.with(1, 100)) {
            renewer(new NamedToken("one", server.openBao("a")), new NamedToken("empty", server.openBao(" ")),
                    new NamedToken("two", server.openBao("a")), new NamedToken("three", server.openBao("b"))).renewDue();

            assertThat(server.renewed).containsExactly("a", "b");
        }
    }

    @Test
    void theDefaultsAreTwoThirdsOfThePeriodAndSixHours() {
        var settings = new TokenRenewalSettings(List.of());

        assertThat(settings.share()).isEqualTo(0.66);
        assertThat(settings.interval()).isEqualTo(Duration.ofHours(6));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 1, -0.5, Double.NaN})
    void aShareOutsideZeroToOneIsRefused(double share) {
        assertThatThrownBy(() -> new TokenRenewalSettings(List.of(), share, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
