package info.zwyssig.massif.openbao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenBaoTest {

    private static final SecretLocation LOCATION = new SecretLocation("secret", "app/db");
    private static final String VALUE = "value-that-must-not-show";

    @Test
    void readsTheFieldsOfASecret() {
        try (var server = FakeOpenBao.answering(200,
                "{\"data\":{\"data\":{\"password\":\"" + VALUE + "\",\"port\":5432,\"none\":null},\"metadata\":{}}}")) {
            Answer<Secret> answer = new OpenBao(server.settings()).read(LOCATION);

            assertThat(answer).isEqualTo(new Answer.Found<>(new Secret(Map.of("password", VALUE, "port", "5432"))));
            assertThat(server.requests).containsExactly("GET /v1/secret/data/app/db");
            assertThat(server.tokens).containsExactly(FakeOpenBao.TOKEN);
        }
    }

    @Test
    void readsTheMetadataWithoutAskingForTheSecret() {
        try (var server = FakeOpenBao.answering(200,
                "{\"data\":{\"current_version\":3,\"updated_time\":\"2026-08-04T02:24:06.945319214Z\"}}")) {
            Answer<SecretMetadata> answer = new OpenBao(server.settings()).metadata(LOCATION);

            assertThat(answer).isEqualTo(new Answer.Found<>(
                    new SecretMetadata(3, Optional.of(Instant.parse("2026-08-04T02:24:06.945319214Z")))));
            assertThat(server.requests).containsExactly("GET /v1/secret/metadata/app/db");
        }
    }

    @Test
    void understandsATimeWithAnOffset() {
        try (var server = FakeOpenBao.answering(200,
                "{\"data\":{\"current_version\":1,\"updated_time\":\"2026-08-04T04:00:00+02:00\"}}")) {
            assertThat(new OpenBao(server.settings()).metadata(LOCATION)).isEqualTo(new Answer.Found<>(
                    new SecretMetadata(1, Optional.of(Instant.parse("2026-08-04T02:00:00Z")))));
        }
    }

    @Test
    void metadataWithoutAReadableTimeStillGivesTheVersion() {
        try (var server = FakeOpenBao.answering(200,
                "{\"data\":{\"current_version\":1,\"updated_time\":\"yesterday\"}}")) {
            assertThat(new OpenBao(server.settings()).metadata(LOCATION))
                    .isEqualTo(new Answer.Found<>(new SecretMetadata(1, Optional.empty())));
        }
    }

    @Test
    void aSecretThatIsNotThereIsMissing() {
        try (var server = FakeOpenBao.answering(404, "{\"errors\":[]}")) {
            assertThat(new OpenBao(server.settings()).read(LOCATION)).isInstanceOf(Answer.Missing.class);
            assertThat(new OpenBao(server.settings()).metadata(LOCATION)).isInstanceOf(Answer.Missing.class);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aTokenThatMayNotReadIsRefused(int status) {
        try (var server = FakeOpenBao.answering(status, "")) {
            assertThat(new OpenBao(server.settings()).read(LOCATION))
                    .isEqualTo(new Answer.Refused<>("HTTP " + status));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void anOpenBaoThatCannotServeNowIsUnavailable(int status) {
        try (var server = FakeOpenBao.answering(status, "")) {
            assertThat(new OpenBao(server.settings()).read(LOCATION))
                    .isEqualTo(new Answer.Unavailable<>("HTTP " + status));
        }
    }

    @Test
    void anOpenBaoThatIsNotThereIsUnavailable() {
        var server = FakeOpenBao.answering(200, "{}");
        OpenBaoSettings settings = server.settings();
        server.close();

        assertThat(new OpenBao(settings).read(LOCATION)).isInstanceOf(Answer.Unavailable.class);
    }

    @Test
    void anAnswerThatStopsHalfwayEndsAtTheTimeout() {
        try (var server = FakeOpenBao.stallingInTheBody()) {
            Answer<Secret> answer = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> new OpenBao(server.settings(Duration.ofMillis(300))).read(LOCATION));

            assertThat(answer).isInstanceOf(Answer.Unavailable.class);
        }
    }

    @Test
    void anInterruptEndsTheRequestAndStaysVisibleToTheCaller() {
        try (var server = FakeOpenBao.stallingInTheBody()) {
            Thread.currentThread().interrupt();
            Answer<Secret> answer = new OpenBao(server.settings()).read(LOCATION);

            boolean interrupted = Thread.interrupted();
            assertThat(answer).isInstanceOf(Answer.Unavailable.class);
            assertThat(interrupted).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json " + VALUE, "[]", "{\"data\":{}}", "{\"data\":{\"data\":\"" + VALUE + "\"}}",
        "{\"data\":{\"data\":{\"password\":\"" + VALUE})
    void anAnswerOfAnotherFormIsUnreadableAndNotQuoted(String body) {
        try (var server = FakeOpenBao.answering(200, body)) {
            Answer<Secret> answer = new OpenBao(server.settings()).read(LOCATION);

            assertThat(answer).isInstanceOf(Answer.Unreadable.class);
            assertThat(answer.toString()).doesNotContain(VALUE);
        }
    }

    @Test
    void metadataWithoutAVersionIsUnreadable() {
        try (var server = FakeOpenBao.answering(200, "{\"data\":{}}")) {
            assertThat(new OpenBao(server.settings()).metadata(LOCATION)).isInstanceOf(Answer.Unreadable.class);
        }
    }

    @Test
    void aRedirectIsNotFollowedSoTheTokenGoesNowhereElse() {
        try (var server = FakeOpenBao.answering(307, "")) {
            assertThat(new OpenBao(server.settings()).read(LOCATION)).isEqualTo(new Answer.Unreadable<>("HTTP 307"));
            assertThat(server.requests).hasSize(1);
        }
    }

    @Test
    void theTokenCheckAsksOpenBaoAboutTheTokenItself() {
        try (var server = FakeOpenBao.answering(200, "{\"data\":{}}")) {
            assertThat(new OpenBao(server.settings()).checkToken()).isInstanceOf(Answer.Found.class);
            assertThat(server.requests).containsExactly("GET /v1/auth/token/lookup-self");
        }
    }

    @Test
    void theTokenCheckTellsARefusedToken() {
        try (var server = FakeOpenBao.answering(403, "")) {
            assertThat(new OpenBao(server.settings()).checkToken()).isInstanceOf(Answer.Refused.class);
        }
    }
}
