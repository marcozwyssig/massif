package info.zwyssig.massif.login;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedKeyManager;

/** Real certificates, made by keytool: of an authority the server knows, and of another one. */
final class Certificates {

    static final String PASSWORD = "changeit";
    private static final List<String> VALID = List.of("-validity", "30");

    final Path keys;
    final Path authorities;
    private final KeyStore store;

    Certificates(Path directory) throws GeneralSecurityException, IOException {
        keys = directory.resolve("keys.p12");
        authorities = directory.resolve("authorities.p12");
        authority("known");
        authority("other");
        issued("server", "CN=server", "known", "-ext", "san=ip:127.0.0.1,dns:localhost");
        issued("node-a", "CN=node-a, O=Example", "known");
        issued("stranger", "CN=stranger", "known");
        issued("tricky", "CN=\"x,CN=node-a\", O=Example", "known");
        issued("nameless", "O=Example", "known");
        issued("foreign", "CN=node-a, O=Example", "other");
        keytool("node-a-expired", "CN=node-a, O=Example", "-signer", "known", "-startdate", "-10d", "-validity", "5");
        store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keys)) {
            store.load(in, PASSWORD.toCharArray());
        }
        KeyStore known = KeyStore.getInstance("PKCS12");
        known.load(null, null);
        known.setCertificateEntry("known", store.getCertificate("known"));
        try (OutputStream out = Files.newOutputStream(authorities)) {
            known.store(out, PASSWORD.toCharArray());
        }
    }

    /** For a product that lets browsers in without a certificate. */
    String[] serverSettings() {
        return new String[] {"--server.ssl.key-store=" + keys, "--server.ssl.key-store-password=" + PASSWORD,
            "--server.ssl.key-alias=server", "--server.ssl.trust-store=" + authorities,
            "--server.ssl.trust-store-password=" + PASSWORD, "--server.ssl.client-auth=want"};
    }

    /** A client that shows this certificate whatever the server asks for, or none. */
    SSLContext client(String alias) throws GeneralSecurityException, IOException {
        KeyStore known = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(authorities)) {
            known.load(in, PASSWORD.toCharArray());
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(known);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(alias == null ? null : new KeyManager[] {new Always(
                (PrivateKey) store.getKey(alias, PASSWORD.toCharArray()),
                Arrays.stream(store.getCertificateChain(alias)).map(X509Certificate.class::cast)
                        .toArray(X509Certificate[]::new))}, trust.getTrustManagers(), null);
        return context;
    }

    private void authority(String alias) throws IOException {
        var options = new ArrayList<>(VALID);
        options.addAll(List.of("-ext", "bc:c"));
        keytool(alias, "CN=Authority " + alias, options.toArray(String[]::new));
    }

    private void issued(String alias, String name, String signer, String... more) throws IOException {
        var options = new ArrayList<>(VALID);
        options.addAll(List.of("-signer", signer));
        options.addAll(List.of(more));
        keytool(alias, name, options.toArray(String[]::new));
    }

    private void keytool(String alias, String name, String... options) throws IOException {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", alias, "-dname", name, "-keyalg", "EC", "-groupname", "secp256r1",
                "-keystore", keys.toString(), "-storetype", "PKCS12", "-storepass", PASSWORD));
        command.addAll(List.of(options));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        try {
            if (process.waitFor() != 0) {
                throw new IllegalStateException(output);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static final class Always extends X509ExtendedKeyManager {

        private final PrivateKey key;
        private final X509Certificate[] chain;

        Always(PrivateKey key, X509Certificate[] chain) {
            this.key = key;
            this.chain = chain;
        }

        @Override
        public String chooseEngineClientAlias(String[] keyType, Principal[] issuers, SSLEngine engine) {
            return "always";
        }

        @Override
        public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
            return "always";
        }

        @Override
        public String[] getClientAliases(String keyType, Principal[] issuers) {
            return new String[] {"always"};
        }

        @Override
        public X509Certificate[] getCertificateChain(String alias) {
            return chain.clone();
        }

        @Override
        public PrivateKey getPrivateKey(String alias) {
            return key;
        }

        @Override
        public String[] getServerAliases(String keyType, Principal[] issuers) {
            return null;
        }

        @Override
        public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
            return null;
        }
    }
}
