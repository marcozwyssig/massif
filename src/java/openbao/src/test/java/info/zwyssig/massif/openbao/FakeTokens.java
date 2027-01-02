package info.zwyssig.massif.openbao;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** An OpenBao that knows about tokens: each has the same time left, and it records which ones were renewed. */
final class FakeTokens implements AutoCloseable {

    final List<String> renewed = new CopyOnWriteArrayList<>();
    volatile int lookupStatus = 200;
    volatile String refusedToken = "";
    private final HttpServer server;

    private FakeTokens(String lookup) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v1/auth/token/lookup-self", exchange -> {
            byte[] bytes = lookup.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(lookupStatus, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/v1/auth/token/renew-self", exchange -> {
            String token = exchange.getRequestHeaders().getFirst("X-Vault-Token");
            boolean post = exchange.getRequestMethod().equals("POST");
            renewed.add(token);
            exchange.sendResponseHeaders(!post ? 405 : token.equals(refusedToken) ? 403 : 204, -1);
            exchange.close();
        });
        server.start();
    }

    static FakeTokens with(long ttl, long period) {
        return new FakeTokens("{\"data\":{\"ttl\":" + ttl + ",\"period\":" + period + "}}");
    }

    static FakeTokens answering(String lookup) {
        return new FakeTokens(lookup);
    }

    OpenBao openBao(String token) {
        return new OpenBao(new OpenBaoSettings("http://127.0.0.1:" + server.getAddress().getPort(), token,
                Duration.ofSeconds(5)));
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
