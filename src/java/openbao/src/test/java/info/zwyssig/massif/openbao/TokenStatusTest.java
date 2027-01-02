package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TokenStatusTest {

    @ParameterizedTest(name = "{2}")
    @CsvSource({
        "1000, false, just renewed",
        "341, false, just before the share has passed",
        "340, true, exactly when the share has passed",
        "1, true, nearly run out",
        "0, true, run out"
    })
    void aTokenIsDueOnceTheShareOfItsPeriodHasPassed(long remaining, boolean due, String when) {
        var status = new TokenStatus(Duration.ofSeconds(remaining), Duration.ofSeconds(1000));

        assertThat(status.due(0.66)).as(when).isEqualTo(due);
    }

    @ParameterizedTest
    @CsvSource({"1000", "0"})
    void aTokenWithoutAPeriodIsDueRatherThanForgotten(long remaining) {
        assertThat(new TokenStatus(Duration.ofSeconds(remaining), Duration.ZERO).due(0.66)).isTrue();
    }
}
