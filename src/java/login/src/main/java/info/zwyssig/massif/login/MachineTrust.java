package info.zwyssig.massif.login;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * The product's decision about a client certificate. The server has checked before that an authority it knows issued the
 * certificate and that it has not expired. That alone lets no machine in: the same authority may have issued others.
 */
@FunctionalInterface
public interface MachineTrust {

    /** @param chain the machine's certificate first, then those of the authorities that issued it */
    boolean trusts(List<X509Certificate> chain);
}
