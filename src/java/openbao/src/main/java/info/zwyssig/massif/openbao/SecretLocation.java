package info.zwyssig.massif.openbao;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * The place of one secret in the key-value store.
 *
 * @param mount where the store is mounted, such as {@code secret}
 * @param path  the secret's path in it, such as {@code app/db}, without {@code data/} or {@code metadata/}
 */
public record SecretLocation(String mount, String path) {

    public SecretLocation {
        check("mount", mount);
        check("path", path);
    }

    /** A part such as {@code ..} would read another secret than the one the product named. */
    private static void check(String what, String value) {
        if (value == null || Arrays.stream(value.split("/", -1))
                .anyMatch(part -> part.isBlank() || part.equals(".") || part.equals(".."))) {
            throw new IllegalArgumentException("the " + what + " of a secret has an empty part, '.' or '..': " + value);
        }
    }

    String url(String kind) {
        return encoded(mount) + "/" + kind + "/" + encoded(path);
    }

    private static String encoded(String value) {
        return Arrays.stream(value.split("/"))
                .map(part -> URLEncoder.encode(part, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(Collectors.joining("/"));
    }

    @Override
    public String toString() {
        return mount + "/" + path;
    }
}
