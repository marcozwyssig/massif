# massif

The shared foundation of the `*ctl` products: what netctl and infractl have in common and what needs no product
knowledge. Today that is one Java library, `consensus`: the Raft wiring (Apache Ratis), the mTLS material, and the
table that records the last applied log index. The repository was called `platform` until December 2026.

A product's delivery (build, test, release, deploy) is not here. That is
[simplon](https://github.com/marcozwyssig/simplon).

## Use it

The library is in this repository's Maven registry on GitHub Packages:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://maven.pkg.github.com/marcozwyssig/massif") {
            credentials {
                username = "token"
                password = System.getenv("GITHUB_TOKEN")
            }
            content { includeGroup("info.zwyssig.massif") }
        }
    }
}

// build.gradle.kts
implementation("info.zwyssig.massif:consensus:<version>")
```

GitHub asks every reader for a token with `read:packages`, although this repository is public.

The product's Liquibase master includes the applied-index table:
`<include file="db/changelog/massif-raft-applied-index.xml"/>`.

## Work on it

    ./massif.sh test unit       compile and run the JUnit tests, in Docker
    ./massif.sh support layout  show the tree against simplon's directory template

A release is started by hand: the workflow `Release` with a version such as `v0.1.0`, first as a dry run. It asks
for a green CI run of the commit, packs and checks the jar, uploads it and then pushes the tag. A published version cannot be replaced; a mistake costs a new version.
