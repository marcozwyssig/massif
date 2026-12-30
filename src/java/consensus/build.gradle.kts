plugins {
    `java-library`
    `maven-publish`
    id("io.spring.dependency-management") version "1.1.7"
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:4.0.7")
    }
}

dependencies {
    // Spring wiring only (no Vaadin, no web): @Configuration/@Bean/@Component/@Profile + auto-config + tx.
    api("org.springframework.boot:spring-boot-autoconfigure")
    // Optional: the health indicator is there only for a product that has Spring Boot health itself.
    compileOnly("org.springframework.boot:spring-boot-health")
    compileOnly("com.fasterxml.jackson.core:jackson-annotations") // Health carries them; without them javac warns
    api("org.springframework:spring-context")
    api("org.springframework:spring-tx")
    api("jakarta.persistence:jakarta.persistence-api")
    api("org.slf4j:slf4j-api")

    // consensus: Apache Ratis (Raft).
    api("org.apache.ratis:ratis-server:3.1.3")
    api("org.apache.ratis:ratis-client:3.1.3")
    api("org.apache.ratis:ratis-grpc:3.1.3")
    api("org.apache.ratis:ratis-common:3.1.3")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-health")
    testCompileOnly("com.fasterxml.jackson.core:jackson-annotations")
    testImplementation("org.springframework.boot:spring-boot-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-jdbc-test")
    testImplementation("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-liquibase")
    runtimeOnly("org.postgresql:postgresql")
    // Gradle 9 no longer auto-provides the JUnit Platform launcher on the test runtime classpath, and
    // this standalone module has no transitive that pulls it. Declare it explicitly; version managed by the spring-boot-dependencies BOM (JUnit BOM).
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // The in-JVM Raft servers of the Multi-Raft tests need a metrics implementation;
    // ratis-metrics-api only ships the loader. Products supply it at runtime themselves.
    testRuntimeOnly("org.apache.ratis:ratis-metrics-default:3.1.3")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("-Xshare:off")
}

publishing {
    publications {
        create<MavenPublication>("consensus") {
            from(components["java"])
            // The dependencies above take their versions from the Spring BOM. A consumer reads the published
            // metadata, so it names the resolved versions.
            versionMapping {
                usage("java-api") { fromResolutionOf("runtimeClasspath") }
                usage("java-runtime") { fromResolutionResult() }
            }
        }
    }
}
