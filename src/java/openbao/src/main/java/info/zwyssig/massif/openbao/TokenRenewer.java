package info.zwyssig.massif.openbao;

import info.zwyssig.massif.openbao.TokenRenewalSettings.NamedToken;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Renews the product's tokens in the background while the application runs, on a thread of its own, so a product needs
 * no scheduling of Spring. A failure is logged and tried again at the next check: the token is still valid for a while.
 */
public class TokenRenewer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TokenRenewer.class);

    private final TokenRenewalSettings settings;
    private final List<NamedToken> tokens;
    private ScheduledExecutorService thread;

    public TokenRenewer(TokenRenewalSettings settings) {
        this.settings = settings;
        Set<OpenBao.Access> seen = new HashSet<>();
        List<NamedToken> distinct = new ArrayList<>();
        for (NamedToken token : settings.tokens()) {
            if (token.openBao().hasToken() && seen.add(token.openBao().access())) {
                distinct.add(token);
            }
        }
        this.tokens = List.copyOf(distinct);
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        log.info("OpenBao tokens to keep valid: {}", tokens.stream().map(NamedToken::name).toList());
        thread = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("openbao-token-renewal").factory());
        long nanos = settings.interval().toNanos();
        thread.scheduleWithFixedDelay(this::renewDue, nanos, nanos, TimeUnit.NANOSECONDS);
    }

    @Override
    public synchronized void stop() {
        if (isRunning()) {
            thread.shutdownNow();
            thread = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return thread != null;
    }

    /** One check of every token. Never throws: an exception would end the schedule. */
    void renewDue() {
        for (NamedToken token : tokens) {
            if (Thread.currentThread().isInterrupted()) {
                return; // the application stops
            }
            try {
                renewIfDue(token);
            } catch (RuntimeException e) {
                log.warn("OpenBao token {}: the check failed, next try in {}: {}", token.name(), settings.interval(),
                        e.getClass().getSimpleName());
            }
        }
    }

    private void renewIfDue(NamedToken token) {
        switch (token.openBao().tokenStatus()) {
            case Answer.Found<TokenStatus>(TokenStatus status) -> {
                if (status.due(settings.share())) {
                    renew(token, status);
                }
            }
            case Answer<TokenStatus> failed -> log.warn("OpenBao token {}: no status, next try in {}: {}",
                    token.name(), settings.interval(), failed);
        }
    }

    private void renew(NamedToken token, TokenStatus status) {
        switch (token.openBao().renewToken()) {
            case Answer.Found<Void> done -> log.info("OpenBao token {}: renewed, {} of {} were left", token.name(),
                    status.remaining(), status.period());
            case Answer<Void> failed -> log.warn("OpenBao token {}: not renewed, next try in {}: {}", token.name(),
                    settings.interval(), failed);
        }
    }
}
