package info.zwyssig.massif.login;

import java.util.List;

/**
 * Access for machines with a client certificate, as a bean of the product. The server has to ask for one without
 * insisting, {@code server.ssl.client-auth=want}, so that a browser still gets in.
 *
 * @param trust which machines are trusted
 * @param paths patterns of the paths that are for machines only; they need not be part of the {@link ApiSettings}
 */
public record MachineSettings(MachineTrust trust, List<String> paths) {

    public MachineSettings {
        if (trust == null) {
            throw new IllegalArgumentException("the access for machines has no decision which ones are trusted");
        }
        paths = List.copyOf(paths);
        if (paths.isEmpty()) {
            throw new IllegalArgumentException("the access for machines has no paths");
        }
    }
}
