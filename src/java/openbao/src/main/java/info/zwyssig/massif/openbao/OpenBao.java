package info.zwyssig.massif.openbao;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads from one OpenBao with one token. Works without Spring, for a product that needs a secret before its
 * application context exists.
 *
 * <p>No method throws because of OpenBao or the network; the {@link Answer} tells what happened.
 */
public class OpenBao {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final OpenBaoSettings settings;
    private final HttpClient http;

    public OpenBao(OpenBaoSettings settings) {
        // No redirects, which is also the JDK's default: the token must not go to another address.
        this(settings, HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(settings.timeout())
                .build());
    }

    /** With the product's own client, for example one that trusts the product's certificate authority. */
    public OpenBao(OpenBaoSettings settings, HttpClient http) {
        this.settings = settings;
        this.http = http;
    }

    /** The address, for messages. */
    public String address() {
        return settings.address();
    }

    /** The newest version of a secret. */
    public Answer<Secret> read(SecretLocation location) {
        return get(location.url("data"), body -> secret(body.path("data").path("data")));
    }

    /** Whether and since when a secret is there. Does not fetch the secret itself. */
    public Answer<SecretMetadata> metadata(SecretLocation location) {
        return get(location.url("metadata"), body -> metadata(body.path("data")));
    }

    /** Asks OpenBao about the token itself. {@link Answer.Found} means that it is accepted, and holds no value. */
    public Answer<Void> checkToken() {
        return switch (get("auth/token/lookup-self", Optional::of)) {
            case Answer.Found<JsonNode> accepted -> new Answer.Found<>(null);
            case Answer.Missing<JsonNode> missing -> new Answer.Unreadable<>("HTTP 404");
            case Answer.Refused<JsonNode>(String reason) -> new Answer.Refused<>(reason);
            case Answer.Unavailable<JsonNode>(String reason) -> new Answer.Unavailable<>(reason);
            case Answer.Unreadable<JsonNode>(String reason) -> new Answer.Unreadable<>(reason);
        };
    }

    /** How long the token is still valid. */
    public Answer<TokenStatus> tokenStatus() {
        return get("auth/token/lookup-self", body -> tokenStatus(body.path("data")));
    }

    /** Gives the token its whole period again. {@link Answer.Found} means that it worked, and holds no value. */
    public Answer<Void> renewToken() {
        return send(request("auth/token/renew-self", true).POST(HttpRequest.BodyPublishers.noBody()).build(),
                response -> response.statusCode() / 100 == 2 ? new Answer.Found<>(null) : failure(response.statusCode()));
    }

    boolean hasToken() {
        return !settings.token().isEmpty();
    }

    /** Equal for two clients that use the same token at the same address. */
    Access access() {
        return new Access(settings.address(), settings.token());
    }

    record Access(String address, String token) {

        @Override
        public String toString() {
            return "Access[address=" + address + ", token=***]";
        }
    }

    /** Any answer over HTTP, whatever its status; not {@link Answer.Found} only when there was none. */
    Answer<HttpResponse<String>> exchange(String path, boolean withToken) {
        return send(request(path, withToken).GET().build(), Answer.Found::new);
    }

    private HttpRequest.Builder request(String path, boolean withToken) {
        var request = HttpRequest.newBuilder(URI.create(settings.address() + "/v1/" + path));
        return withToken ? request.header("X-Vault-Token", settings.token()) : request;
    }

    private <T> Answer<T> get(String path, Function<JsonNode, Optional<T>> reader) {
        return send(request(path, true).GET().build(), response -> answer(response, reader));
    }

    private <T> Answer<T> send(HttpRequest request, Function<HttpResponse<String>, Answer<T>> reader) {
        // The request's own timeout ends with the headers on some JDKs, so the wait covers the whole answer here.
        CompletableFuture<HttpResponse<String>> sent = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return reader.apply(sent.get(settings.timeout().toNanos(), TimeUnit.NANOSECONDS));
        } catch (TimeoutException e) {
            sent.cancel(true);
            return new Answer.Unavailable<>("no answer within " + settings.timeout());
        } catch (InterruptedException e) {
            sent.cancel(true);
            Thread.currentThread().interrupt();
            return new Answer.Unavailable<>("interrupted");
        } catch (ExecutionException e) {
            return new Answer.Unavailable<>(e.getCause().getClass().getSimpleName()); // its message may quote a header
        }
    }

    private static <T> Answer<T> answer(HttpResponse<String> response, Function<JsonNode, Optional<T>> reader) {
        if (response.statusCode() != 200) {
            return failure(response.statusCode());
        }
        Optional<JsonNode> body = json(response.body());
        if (body.isEmpty()) {
            return new Answer.Unreadable<>("not JSON");
        }
        return reader.apply(body.get()).<Answer<T>>map(Answer.Found::new)
                .orElseGet(() -> new Answer.Unreadable<>("the answer has another form than expected"));
    }

    /** Empty for a text that is no JSON. The exception is dropped, because it could quote a secret. */
    static Optional<JsonNode> json(String text) {
        try {
            return Optional.of(JSON.readTree(text));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private static <T> Answer<T> failure(int status) {
        String reason = "HTTP " + status;
        if (status == 404) {
            return new Answer.Missing<>();
        }
        if (status == 401 || status == 403) {
            return new Answer.Refused<>(reason);
        }
        if (status == 429 || status >= 500) {
            return new Answer.Unavailable<>(reason);
        }
        return new Answer.Unreadable<>(reason);
    }

    static Optional<TokenStatus> tokenStatus(JsonNode data) {
        if (!data.isObject()) {
            return Optional.empty();
        }
        return Optional.of(new TokenStatus(seconds(data.path("ttl")), seconds(data.path("period"))));
    }

    private static Duration seconds(JsonNode value) {
        return value.isIntegralNumber() ? Duration.ofSeconds(value.longValue()) : Duration.ZERO;
    }

    private static Optional<Secret> secret(JsonNode data) {
        if (!data.isObject()) {
            return Optional.empty();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        data.properties().forEach(field -> {
            JsonNode value = field.getValue();
            if (!value.isNull()) {
                fields.put(field.getKey(), value.isString() ? value.stringValue() : value.toString());
            }
        });
        return Optional.of(new Secret(fields));
    }

    private static Optional<SecretMetadata> metadata(JsonNode data) {
        JsonNode version = data.path("current_version");
        if (!version.isIntegralNumber()) {
            return Optional.empty();
        }
        return Optional.of(new SecretMetadata(version.longValue(), time(data.path("updated_time"))));
    }

    private static Optional<Instant> time(JsonNode value) {
        try {
            return value.isString() ? Optional.of(OffsetDateTime.parse(value.stringValue()).toInstant()) : Optional.empty();
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
