package info.zwyssig.massif.login;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Gives a product the {@link CurrentCaller}. Opens and closes nothing by itself. */
@AutoConfiguration
public class LoginAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CurrentCaller currentCaller() {
        return new SecurityContextCaller();
    }

    @Bean
    SignInReports massifSignInReports(ObjectProvider<SignInListener> listeners) {
        return new SignInReports(listeners);
    }
}
