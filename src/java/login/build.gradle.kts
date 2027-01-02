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

// The tests with Vaadin in the classpath. All others run without it, as a product without Vaadin does.
val vaadinTest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[vaadinTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[vaadinTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    api("org.springframework.boot:spring-boot-autoconfigure")
    implementation("org.slf4j:slf4j-api")
    // Puts Spring Security's filters into the server. Its own rules step back, because this library always has one.
    api("org.springframework.boot:spring-boot-security")
    api("org.springframework.security:spring-security-config")
    api("org.springframework.security:spring-security-web")
    api("org.springframework.security:spring-security-oauth2-client")
    api("org.springframework.security:spring-security-oauth2-resource-server")
    implementation("org.springframework.security:spring-security-oauth2-jose")

    compileOnly("jakarta.servlet:jakarta.servlet-api")
    // Optional: Vaadin's own rules are there only for a product that has Vaadin itself.
    compileOnly("com.vaadin:vaadin-spring:25.2.6")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    vaadinTest.implementationConfigurationName("com.vaadin:vaadin-spring:25.2.6") {
        exclude(module = "vaadin-dev-server")
    }
}

val testWithVaadin = tasks.register<Test>("vaadinTest") {
    testClassesDirs = vaadinTest.output.classesDirs
    classpath = vaadinTest.runtimeClasspath
}
tasks.test { finalizedBy(testWithVaadin) }

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = 3 // each test class starts products of its own, on ports of their own
    jvmArgs("-Xshare:off")
}

publishing {
    publications {
        create<MavenPublication>("login") {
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
