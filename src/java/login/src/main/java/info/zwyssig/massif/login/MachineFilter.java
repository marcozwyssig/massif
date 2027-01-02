package info.zwyssig.massif.login;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import javax.naming.NamingException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets a machine in by the client certificate of its connection, if the product trusts it. A certificate that is not
 * trusted counts as none. Who also brings a token acts as the person of that token, because the check of tokens comes later.
 */
final class MachineFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(MachineFilter.class);
    private static final String CHAIN = "jakarta.servlet.request.X509Certificate";

    private final MachineTrust trust;
    private final SignInReports reports;

    MachineFilter(MachineTrust trust, SignInReports reports) {
        this.trust = trust;
        this.reports = reports;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain next)
            throws ServletException, IOException {
        if (!fromABrowser(request) && request.getAttribute(CHAIN) instanceof X509Certificate[] chain && chain.length > 0) {
            Optional<String> name = commonName(chain[0].getSubjectX500Principal().getName());
            Optional<String> refusal = refusal(List.of(chain), name);
            reports.certificate(encoded(chain[0]), name, refusal);
            if (refusal.isEmpty()) {
                signIn(name.orElseThrow());
            }
        }
        next.doFilter(request, response);
    }

    /**
     * A browser shows a certificate it holds by itself, also when another site causes the request. Every browser sends
     * these headers then, and a page cannot leave them out.
     */
    private static boolean fromABrowser(HttpServletRequest request) {
        return request.getHeader("Sec-Fetch-Site") != null || request.getHeader("Origin") != null;
    }

    static boolean isMachine(Authentication authentication) {
        return authentication instanceof PreAuthenticatedAuthenticationToken && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(MachineAuthority.class::isInstance);
    }

    private static void signIn(String name) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new PreAuthenticatedAuthenticationToken(name, "", List.of(new MachineAuthority())));
        SecurityContextHolder.setContext(context);
    }

    /** Why this machine stays out; empty if it is trusted. */
    private Optional<String> refusal(List<X509Certificate> chain, Optional<String> name) {
        String subject = chain.getFirst().getSubjectX500Principal().getName().replaceAll("\\p{Cntrl}", "?");
        String reason;
        if (name.isEmpty()) {
            reason = "its certificate does not have exactly one common name";
            log.warn("refused a machine, {}: {}", reason, subject);
            return Optional.of(reason);
        }
        try {
            if (trust.trusts(chain)) {
                return Optional.empty();
            }
            reason = "the product does not trust its certificate";
            log.warn("refused a machine, {}: {}", reason, subject);
        } catch (RuntimeException e) {
            reason = "the product failed to decide about its certificate";
            log.warn("refused a machine, {}: {}", reason, subject, e);
        }
        return Optional.of(reason);
    }

    private static byte[] encoded(X509Certificate certificate) {
        try {
            return certificate.getEncoded();
        } catch (CertificateEncodingException e) {
            throw new IllegalStateException(e); // it has just come over the network in this form
        }
    }

    /** Read by a parser: a common name can itself contain "CN=". */
    private static Optional<String> commonName(String subject) {
        var names = new ArrayList<Object>();
        try {
            for (Rdn part : new LdapName(subject).getRdns()) {
                var attribute = part.toAttributes().get("CN");
                if (attribute != null) {
                    names.addAll(Collections.list(attribute.getAll()));
                }
            }
        } catch (NamingException e) {
            return Optional.empty();
        }
        return names.size() == 1 && names.getFirst() instanceof String name && !name.isBlank()
                ? Optional.of(name) : Optional.empty();
    }
}
