# CLAUDE.md

Briefing for Claude Code working on **massif**, the product-agnostic foundation of the products suone (network
automation) and mazot (servers and IT services). Read this, then `README.md`. suone was called `netctl`, mazot
`infractl`, and this repository `platform` until December 2026.

## What this is

MECHANISM only: replication machinery - Raft wiring, mTLS material, appliedIndex persistence - and reading secrets from
OpenBao. Products ship their own
data models. The invariant: **"gleiche Maschine, anderer Katalog"** - no product-specific data or models belong here.
If a change requires product knowledge, it belongs in the product repo, not here.

Beside the Java library stands **massif-estate**, a small Python package with the commands an operator's repository
needs around simplon: carrier, secrets, host, up, down, stop, start, version. The same invariant holds: names, paths
and lists come from the caller's manifest, never from the code.

Web components do not belong here but in [facette](https://github.com/marcozwyssig/facette). Products use facette for
everything it has, and a general component that it lacks is added there.

The delivery kernel lives in [simplon](https://github.com/marcozwyssig/simplon). `massif.yaml` is this repository's
manifest; `.github/workflows/` is generated from it (`./massif.sh support workflows`), never edited by hand.

## Layout

    src/java/consensus/       Gradle module :consensus, group info.zwyssig.massif, tests in src/test
    src/java/openbao/         Gradle module :openbao, reading secrets; does not need :consensus
    src/python/estate/        the Python package massif-estate, tests in tests/
    src/python/orchestrator/  the pinned simplon version and its lock file
    src/markdown/             older analyses

## How a change reaches a product

suone uses a released version from GitHub Packages. So: merge here, release a version, then bump the version in the
product. A published version is never replaced.

- One release, one version: the jars go to GitHub Packages, then `massif-estate` to PyPI.
- No `version` in a build script: the release passes it, and the Python package takes it from the git tag.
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
    ./massif.sh test estate-unit              Python tests, against a real sshd on this machine
    ./massif.sh build estate-wheel            build the Python wheel, uploads nothing
    ./massif.sh build maven-pack --tag vX.Y.Z  stage the jars under build/maven, uploads nothing
    ./massif.sh test jars --tag vX.Y.Z         check what was staged

## Rules for massif-estate

- No secret in an argument, in output, in a log or in an error message. A refusal names the file, line and name only.
- `ssh`, `ssh-keygen` and `git` are called with argument lists, never through a local shell string.
- It uses simplon and Python's standard library, nothing else. simplon's own commands are called as functions
  (`simplons.py`), never through the launcher: the estate's commands have the same names and would start themselves.
- `support launchers` rewrites `requirements.lock` after a change of the simplon pin.

## Conventions

- All artifacts (code, comments, docs, commits) in English.
- Conventional commits matching the existing log style: `type(scope): summary`.
- AAA tests with goal-stating names, including negative cases.
- Constructor injection; no field injection.
- `JpaRaftAppliedIndexRepository` intentionally keeps `EntityManager` (native SQL, no JPA entity);
  all other new code uses Spring Data JPA.
