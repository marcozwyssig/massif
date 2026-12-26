plugins {
    `java-library`
}

// No version here: a release passes it as -Pversion, and a version set in a build script would override it.
allprojects {
    group = "info.zwyssig.massif"
    repositories { mavenCentral() }
}

subprojects {
    apply(plugin = "java-library")
    extensions.configure<JavaPluginExtension> {
        toolchain { languageVersion.set(JavaLanguageVersion.of(25)) }
    }
    // The same sources give the same jar, so a repeated release run finds the bytes it already uploaded.
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
