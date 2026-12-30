package info.zwyssig.massif.consensus;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** #90: a product with Spring Boot health sees the state of Raft without a class of its own. */
class RaftHealthAutoConfigurationTest {

    private static RaftHealthProbe probe(boolean healthy, String detail) {
        return new RaftHealthProbe(null, null) {
            @Override
            public Status status() {
                return new Status(healthy, detail);
            }
        };
    }

    private static ApplicationContextRunner product(boolean healthy, String detail) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RaftHealthAutoConfiguration.class))
                .withPropertyValues("spring.profiles.active=ratis")
                .withBean(RaftHealthProbe.class, () -> probe(healthy, detail));
    }

    @Test
    @DisplayName("a node that knows its leader is UP under the key raft, with the detail of the probe")
    void aNodeWithALeaderIsUp() {
        product(true, "leader=n1 role=FOLLOWER")
                .withConfiguration(AutoConfigurations.of(HealthContributorRegistryAutoConfiguration.class))
                .run(context -> {
                    // act
                    var raft = (HealthIndicator) context.getBean(HealthContributorRegistry.class).getContributor("raft");

                    // assert
                    assertThat(raft).isNotNull();
                    Health health = raft.health();
                    assertThat(health.getStatus()).isEqualTo(Status.UP);
                    assertThat(health.getDetails()).containsEntry("raft", "leader=n1 role=FOLLOWER");
                });
    }

    @Test
    @DisplayName("a node without a leader is DOWN, with the detail of the probe")
    void aNodeWithoutALeaderIsDown() {
        product(false, "no leader yet").run(context -> {
            // act
            Health health = context.getBean(HealthIndicator.class).health();

            // assert
            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails()).containsEntry("raft", "no leader yet");
        });
    }

    @Test
    @DisplayName("a product that has its own raftHealthIndicator keeps it")
    void theProductsOwnIndicatorWins() {
        // arrange
        HealthIndicator own = () -> Health.unknown().build();

        product(true, "leader=n1").withBean("raftHealthIndicator", HealthIndicator.class, () -> own)
                // assert
                .run(context -> assertThat(context).hasNotFailed().getBean(HealthIndicator.class).isSameAs(own));
    }

    @Test
    @DisplayName("a product without Spring Boot health starts, and has no indicator")
    void aProductWithoutHealthStarts() {
        product(true, "leader=n1").withClassLoader(new FilteredClassLoader("org.springframework.boot.health"))
                // assert
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("raftHealthIndicator"));
    }

    @Test
    @DisplayName("without the ratis profile there is no indicator")
    void withoutRaftThereIsNoIndicator() {
        product(true, "leader=n1").withPropertyValues("spring.profiles.active=")
                // assert
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("raftHealthIndicator"));
    }

    @Test
    @DisplayName("Spring Boot finds the auto-configuration by itself")
    void springBootFindsIt() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
                .contains(RaftHealthAutoConfiguration.class.getName());
    }
}
