package info.zwyssig.massif.openbao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;

/**
 * Makes an {@link OpenBao} from the product's {@link OpenBaoSettings} bean. Without that bean nothing connects. A
 * product with several tokens declares its {@link OpenBao} beans itself.
 *
 * <p>Once the application is ready, every {@link OpenBao} bean's token is checked and the outcome logged. A bad outcome
 * never stops the application.
 *
 * <p>A product that declares a {@link TokenRenewalSettings} bean has its tokens renewed in the background.
 */
@AutoConfiguration
public class OpenBaoAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpenBaoAutoConfiguration.class);

    @Bean
    @ConditionalOnSingleCandidate(OpenBaoSettings.class)
    @ConditionalOnMissingBean
    public OpenBao openBao(OpenBaoSettings settings) {
        return new OpenBao(settings);
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> openBaoTokenCheck(ObjectProvider<OpenBao> all) {
        return ready -> all.orderedStream().forEach(OpenBaoAutoConfiguration::check);
    }

    @Bean
    @ConditionalOnSingleCandidate(TokenRenewalSettings.class)
    @ConditionalOnMissingBean
    public TokenRenewer openBaoTokenRenewer(TokenRenewalSettings settings) {
        return new TokenRenewer(settings);
    }

    private static void check(OpenBao openBao) {
        switch (openBao.checkToken()) {
            case Answer.Found<Void> accepted -> log.info("OpenBao at {} accepts the token", openBao.address());
            case Answer.Refused<Void>(String reason) ->
                log.warn("OpenBao at {} refuses the token: {}", openBao.address(), reason);
            case Answer.Unavailable<Void>(String reason) ->
                log.warn("OpenBao at {} is not available: {}", openBao.address(), reason);
            case Answer.Unreadable<Void>(String reason) ->
                log.warn("OpenBao at {} gave no readable answer: {}", openBao.address(), reason);
            case Answer.Missing<Void> missing ->
                log.warn("OpenBao at {} does not know the token check", openBao.address());
        }
    }
}
