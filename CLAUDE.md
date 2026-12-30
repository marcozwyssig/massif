# CLAUDE.md

Briefing for Claude Code working on **massif**, the product-agnostic Java foundation of the products suone (network
automation) and mazot (servers and IT services). Read this, then `README.md`. suone was called `netctl`, mazot
`infractl`, and this repository `platform` until December 2026.

## What this is

MECHANISM only: replication machinery - Raft wiring, mTLS material, appliedIndex persistence. Products ship their own
data models. The invariant: **"gleiche Maschine, anderer Katalog"** - no product-specific data or models belong here.
If a change requires product knowledge, it belongs in the product repo, not here.

The delivery kernel lives in [simplon](https://github.com/marcozwyssig/simplon). `massif.yaml` is this repository's
manifest; `.github/workflows/` is generated from it (`./massif.sh support workflows`), never edited by hand.

## Layout

    src/java/consensus/       Gradle module :consensus, group info.zwyssig.massif, tests in src/test
    src/python/orchestrator/  the pinned simplon version
    src/markdown/             older analyses

## How a change reaches a product

suone uses a released version from GitHub Packages. So: merge here, release a version, then bump the version in the
product. A published version is never replaced.

- No `version` in a build script: the release passes it.
- `db/changelog/massif-raft-applied-index.xml` keeps its `logicalFilePath` and the changeset's id and author.
  Liquibase identifies the changeset by them, and existing databases already ran it.
- Ratis and Spring Boot follow suone's infrastructure module.

## Java event-model decision (locked)

Decided, not built yet: neither type below is in the code, both come with milestone M4.0 (Replication).

massif ships an **open (non-sealed) `ReplicatedEvent` marker** as a generic bound. Each product
seals its own event catalog and binds `E` via `CatalogStateMachine<E extends ReplicatedEvent>`.
Exhaustiveness is product-side and load-bearing. Do not seal `ReplicatedEvent` here.

## Build and test

    ./massif.sh test unit                     compile + tests, in Docker (Gradle 9, JDK 25)
    ./massif.sh build maven-pack --tag vX.Y.Z  stage the jar under build/maven, uploads nothing
    ./massif.sh test jars --tag vX.Y.Z         check what was staged

## Conventions

- All artifacts (code, comments, docs, commits) in English.
- Conventional commits matching the existing log style: `type(scope): summary`.
- AAA tests with goal-stating names, including negative cases.
- Constructor injection; no field injection.
- `JpaRaftAppliedIndexRepository` intentionally keeps `EntityManager` (native SQL, no JPA entity);
  all other new code uses Spring Data JPA.
