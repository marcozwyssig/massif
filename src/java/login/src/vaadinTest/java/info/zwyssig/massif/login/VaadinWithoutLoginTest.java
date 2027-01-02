package info.zwyssig.massif.login;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VaadinWithoutLoginTest {

    @BeforeEach
    void production() {
        System.setProperty("vaadin.productionMode", "true");
    }

    @AfterEach
    void clear() {
        System.clearProperty("vaadin.productionMode");
    }

    @Test
    void aProductThatRunsOpenRunsOpenWithVaadinToo() {
        try (var open = Product.start(context -> context.registerBean(WithoutLogin.class, () -> new WithoutLogin()))) {
            assertThat(new Browser(Product.address(open)).open("/page").body()).isEqualTo("NOBODY  []");
        }
    }
}
