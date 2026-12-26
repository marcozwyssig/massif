package info.zwyssig.massif;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Minimal Spring Boot configuration for the massif persistence-slice tests (@DataJpaTest). The
 * massif consensus module is a library, not a Spring Boot application, so @DataJpaTest needs a
 * configuration root to bootstrap the JPA context against in-memory H2 (see application.properties in
 * the test resources). It lives in the massif root package so the @DataJpaTest config search finds it
 * from every sub-package (persistence, consensus). Mirrors netctl's PersistenceTestConfig.
 */
@SpringBootApplication
class MassifTestConfig {
}
