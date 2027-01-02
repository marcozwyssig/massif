package info.zwyssig.massif.openbao;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

/** An HTTP server on this machine that gives one prepared answer and records what it was asked. */
final class FakeOpenBao implements AutoCloseable {

    static final String TOKEN = "token-that-must-not-show";

    final List<String> requests = new CopyOnWriteArrayList<>();
    final List<String> tokens = new CopyOnWriteArrayList<>();
    private final CountDownLatch closing = new CountDownLatch(1);
    private final HttpServer server;

    private FakeOpenBao(int status, String body, boolean stallsInTheBody) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
            tokens.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-Vault-Token")));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", "/v1/elsewhere");
            exchange.sendResponseHeaders(status, stallsInTheBody ? bytes.length + 10 : bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.getResponseBody().flush();
            if (stallsInTheBody) {
                try {
                    closing.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.close();
        });
        server.start();
    }

    static FakeOpenBao answering(int status, String body) {
        return new FakeOpenBao(status, body, false);
    }

    static FakeOpenBao stallingInTheBody() {
        return new FakeOpenBao(200, "{", true);
    }

    OpenBaoSettings settings() {
        return settings(Duration.ofSeconds(5));
    }

    OpenBaoSettings settings(Duration timeout) {
        return new OpenBaoSettings("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN, timeout);
    }

    @Override
    public void close() {
        closing.countDown();
        server.stop(0);
    }
}
