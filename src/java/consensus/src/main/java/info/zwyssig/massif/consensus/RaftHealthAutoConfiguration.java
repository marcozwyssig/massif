package info.zwyssig.massif.consensus;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

/**
 * Reports {@link RaftHealthProbe} to Spring Boot under the health key {@code raft}: UP when this node knows a
 * leader, DOWN otherwise. A product that adds {@code raft} to its readiness group is ready only once it can make
 * progress on the replicated log, not merely because its process runs.
 *
 * <p>Apart from {@link MassifConsensusAutoConfiguration}, because Spring Boot health is optional: without it on the
 * classpath this class is not loaded. A product's own bean {@code raftHealthIndicator} wins.
 */
@AutoConfiguration(after = MassifConsensusAutoConfiguration.class)
@ConditionalOnClass(HealthIndicator.class)
@Profile("ratis")
public class RaftHealthAutoConfiguration {

    /** The name of the bean gives the health key: Spring Boot drops {@code HealthIndicator} from it. */
    @Bean
    @ConditionalOnMissingBean(name = "raftHealthIndicator")
    public HealthIndicator raftHealthIndicator(RaftHealthProbe probe) {
        return () -> {
            RaftHealthProbe.Status status = probe.status();
            Health.Builder health = status.healthy() ? Health.up() : Health.down();
            return health.withDetail("raft", status.detail()).build();
        };
    }
}
