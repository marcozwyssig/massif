package info.zwyssig.massif.openbao;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;

/**
 * Where OpenBao is and how to sign in to it. The product reads the values from its own configuration.
 *
 * <p>The address and the token are checked here, because the JDK would later quote a token it cannot send in its
 * error message. Messages of this class name neither value.
 *
 * @param address the base address, such as {@code https://openbao.example:8200}
 * @param token   the token; white space around it is dropped, since a token read from a file ends with a line break
 * @param timeout the longest time for one request, connecting and reading the answer included
 */
public record OpenBaoSettings(String address, String token, Duration timeout) {

    public OpenBaoSettings {
        address = checkedAddress(address);
        token = checkedToken(token);
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("the OpenBao timeout must be longer than zero");
        }
    }

    private static String checkedAddress(String address) {
        URI uri;
        try {
            uri = new URI(address == null ? "" : address.strip());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("the OpenBao address is not a valid URL"); // no cause: it quotes the input
        }
        boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
        if (!http || uri.getHost() == null) {
            throw new IllegalArgumentException("the OpenBao address must be an http or https URL with a host");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("the OpenBao address must have no user, query or fragment");
        }
        return uri.toString().replaceAll("/+$", "");
    }

    private static String checkedToken(String token) {
        String stripped = token == null ? "" : token.strip();
        if (!stripped.chars().allMatch(c -> c > ' ' && c < 127)) {
            throw new IllegalArgumentException("the OpenBao token has a character that a token cannot have");
        }
        return stripped;
    }

    /** Without the token. */
    @Override
    public String toString() {
        return "OpenBaoSettings[address=" + address + ", token=***, timeout=" + timeout + "]";
    }
}
