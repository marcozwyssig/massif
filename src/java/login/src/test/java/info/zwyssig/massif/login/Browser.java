package info.zwyssig.massif.login;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Opens pages as a browser does: keeps cookies and follows redirects, and remembers where it went. */
final class Browser {

    final CookieManager cookies = new CookieManager();
    final List<URI> visited = new ArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
    private final String base;

    Browser(String base) {
        this.base = base;
    }

    HttpResponse<String> open(String path) {
        visited.clear();
        return follow(send(page(URI.create(base + path)).GET().build()));
    }

    /** What a script in a page does. */
    HttpResponse<String> fetch(String path) {
        return send(HttpRequest.newBuilder(URI.create(base + path)).header("Accept", "application/json").build());
    }

    HttpResponse<String> call(String method, String path, String token) {
        return send(HttpRequest.newBuilder(URI.create(base + path)).header("Authorization", "Bearer " + token)
                .header("Accept", "text/html").method(method, HttpRequest.BodyPublishers.noBody()).build());
    }

    HttpResponse<String> post(String path, String csrf) {
        var request = page(URI.create(base + path)).header("Content-Type", "application/x-www-form-urlencoded");
        return send(request.POST(HttpRequest.BodyPublishers.ofString(csrf.isEmpty() ? "" : "_csrf=" + csrf)).build());
    }

    private HttpResponse<String> follow(HttpResponse<String> response) {
        HttpResponse<String> current = response;
        while (current.statusCode() / 100 == 3) {
            if (visited.size() > 12) {
                throw new IllegalStateException("the browser goes round in circles: " + visited);
            }
            URI next = current.uri().resolve(current.headers().firstValue("Location").orElseThrow());
            visited.add(next);
            current = send(page(next).GET().build());
        }
        return current;
    }

    private static HttpRequest.Builder page(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("Accept", "text/html,*/*;q=0.8");
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
