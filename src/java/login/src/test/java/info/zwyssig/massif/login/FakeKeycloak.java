package info.zwyssig.massif.login;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/** A realm with one user, who is always signed in there. Browsers call it localhost, applications 127.0.0.1. */
final class FakeKeycloak implements AutoCloseable {

    static final String SECRET = "hidden-client-secret";
    private static final String BASE = "/realms/app/protocol/openid-connect/";

    final List<String> grants = new CopyOnWriteArrayList<>();
    final List<String> tokens = new CopyOnWriteArrayList<>();
    final List<String> wrongAddress = new CopyOnWriteArrayList<>();
    volatile List<String> roles = List.of("operator");
    volatile List<String> rolesInTheIdToken = List.of();
    volatile String refusal = "invalid_grant";
    volatile String statedIssuer;
    volatile int accessTokenSeconds = 300;
    volatile int refreshStatus = 200;
    volatile int keysAfterSeconds;
    volatile String lastLogin = "";
    private volatile String nonce;
    private final RSAKey key;
    private final HttpServer server;

    FakeKeycloak() {
        try {
            key = new RSAKeyGenerator(2048).keyID("k1").generate();
            server = HttpServer.create(new InetSocketAddress(0), 0);
        } catch (IOException | JOSEException e) {
            throw new IllegalStateException(e);
        }
        statedIssuer = realm().issuer();
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext(BASE + "auth", exchange -> {
            expectHost(exchange, "localhost");
            lastLogin = exchange.getRequestURI().getRawQuery();
            Map<String, String> asked = form(lastLogin);
            nonce = asked.get("nonce");
            exchange.getResponseHeaders().add("Location", asked.get("redirect_uri") + "?code=c1&state="
                    + URLEncoder.encode(asked.get("state"), StandardCharsets.UTF_8));
            answer(exchange, 302, "");
        });
        server.createContext(BASE + "token", exchange -> {
            expectHost(exchange, "127.0.0.1");
            String grant = form(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).get("grant_type");
            grants.add(grant);
            if (grant.equals("refresh_token") && refreshStatus != 200) {
                answer(exchange, refreshStatus, refreshStatus < 500 ? "{\"error\":\"" + refusal + "\"}" : "down");
                return;
            }
            String access = token(realmAccess(roles), "account");
            var idClaims = new HashMap<>(realmAccess(rolesInTheIdToken));
            idClaims.put("nonce", nonce);
            String id = token(idClaims, "app");
            tokens.addAll(List.of(access, id));
            answer(exchange, 200, "{\"access_token\":\"" + access + "\",\"id_token\":\"" + id
                    + "\",\"refresh_token\":\"hidden-refresh-token\",\"token_type\":\"Bearer\",\"expires_in\":"
                    + accessTokenSeconds + "}");
        });
        server.createContext(BASE + "certs", exchange -> {
            expectHost(exchange, "127.0.0.1");
            try {
                Thread.sleep(keysAfterSeconds * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            answer(exchange, 200, new JWKSet(key.toPublicJWK()).toString());
        });
        server.createContext(BASE + "logout", exchange -> answer(exchange, 200, "signed out of Keycloak"));
        server.start();
    }

    KeycloakRealm realm() {
        int port = server.getAddress().getPort();
        return new KeycloakRealm("http://localhost:" + port + "/realms/app", "http://127.0.0.1:" + port + "/realms/app");
    }

    /** As Keycloak does it: for somebody without any role the claim is not there at all. */
    private static Map<String, Object> realmAccess(List<String> roles) {
        return roles.isEmpty() ? Map.of() : Map.of("realm_access", Map.of("roles", roles));
    }

    /** A token signed by this realm. */
    String token(Map<String, Object> claims, String audience) {
        var all = new JWTClaimsSet.Builder().issuer(statedIssuer).subject("id-1").audience(audience)
                .claim("preferred_username", "ada").issueTime(Date.from(Instant.now().minusSeconds(600)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
        claims.forEach(all::claim);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), all.build());
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    static Map<String, String> form(String text) {
        return Arrays.stream(text.split("&")).map(pair -> pair.split("=", 2)).collect(Collectors.toMap(pair -> pair[0],
                pair -> URLDecoder.decode(pair.length > 1 ? pair[1] : "", StandardCharsets.UTF_8)));
    }

    private void expectHost(HttpExchange exchange, String host) {
        if (!exchange.getRequestHeaders().getFirst("Host").startsWith(host + ":")) {
            wrongAddress.add(exchange.getRequestURI().getPath());
        }
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", body.startsWith("{") ? "application/json" : "text/plain");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
