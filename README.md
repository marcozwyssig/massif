# massif

The shared foundation of the products suone (networks) and mazot (servers and IT services): what they have in common and
what needs no product knowledge. suone was called `netctl` and mazot `infractl`; this repository was called `platform`
until December 2026. It holds two things, released together with one version:

- **`consensus`**, a Java library: the Raft wiring (Apache Ratis), the mTLS material, and the table that records the last
  applied log index.
- **[`massif-estate`](src/python/estate/README.md)**, a Python package: the commands with which an operator's repository
  makes a site's machine, its secrets, and deploys the product there.

## What belongs here

- **Here:** infrastructure that any product can use without a change. Where it needs something of the product, the
  product supplies it as a bean or a setting. massif never depends on a product.
- **In the product:** its data model, its events, and everything that knows its domain.
- **Generated, not here:** what cleon-firn generates from a product's model, such as mappings, DTOs and endpoints.

## Delivery

A product's delivery (build, test, release, deploy) is not here. That is
[simplon](https://github.com/marcozwyssig/simplon). `massif-estate` only prepares what simplon needs at a site, and calls
simplon.

## Use the Java library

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
implementation("info.zwyssig.massif:consensus:0.1.1")
```

The releases are the [tags](https://github.com/marcozwyssig/massif/tags) of this repository, without the `v`.

GitHub asks every reader for a token with `read:packages`, although this repository is public.

The product's Liquibase master includes the applied-index table:
`<include file="db/changelog/massif-raft-applied-index.xml"/>`.

## Work on it

    ./massif.sh test unit          compile and run the JUnit tests, in Docker
    ./massif.sh test estate-unit   run the Python tests; they need sshd, ssh, git and openssl on this machine
    ./massif.sh support layout     show the tree against simplon's directory template

A release is started by hand: the workflow `Release` with a version such as `v0.2.0`, first as a dry run. It asks
for a green CI run of the commit, packs and checks the jar, uploads it and pushes the tag. Then it builds the Python
package from the tag, checks it and uploads it to PyPI, which knows `release.yml` and its environment `pypi` as the
publisher. A published version cannot be replaced; a mistake costs a new version.

## License

MIT, see [LICENSE](LICENSE).
