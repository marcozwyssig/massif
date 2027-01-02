"""The site's secrets: a file with random values where any will do and `?` where a person has to know, or the environment."""
from __future__ import annotations

import os
import secrets

from simplon.kernel import log
from simplon.manifest.context import TaskRefused
from simplon.tasks import deploy
from simplon.tasks.carrier import SSH_PRIVATE_KEY_ENV

from massif_estate import operator, values
from massif_estate.site import Site


def random_value() -> str:
    return secrets.token_hex(24)


def write(site: Site) -> None:
    generate = site.settings.generate
    if unknown := [name for name in generate if name not in site.known_secrets]:
        raise TaskRefused(f"`estate: generate:` names {', '.join(unknown)}, which no environment lists under `secret:`")
    names = _names(site)
    values.write_private(site.secrets_file, [
        f"# Secrets of {site.path}. Never commit. Keep a copy in your password manager.",
        *(f"{name}={random_value()}" for name in generate if name in names),
        "# From here on yours to fill in: replace every ?",
        *(f"{name}=?" for name in names if name not in generate),
    ])
    log.ok(f"written: {site.secrets_file}. Fill in every ? there")


def read(site: Site) -> dict[str, str]:
    """The file's values. In a workflow, or without the file, those of the environment."""
    file = site.secrets_file
    given = {name: os.environ[name] for name in _names(site) if os.environ.get(name)}
    if not operator.has(file):
        return _all_needed(site, given)
    if file.stat().st_mode & 0o077:
        raise TaskRefused(f"others on this machine can read {file}: chmod 600 it")
    held = values.read(file)
    values.refuse_open(file, held)
    if both := [name for name in given if name in held]:
        log.info(f"{file} counts, not the environment, which has {', '.join(both)} too")
    return held


def _all_needed(site: Site, given: dict[str, str]) -> dict[str, str]:
    spare = deploy.may_be_unset(site.product.manifest_data(), site.environment.name)
    missing = [name for name in _names(site) if name not in given and name not in spare]
    if not operator.has(site.ssh_key) and not os.environ.get(SSH_PRIVATE_KEY_ENV):
        missing.append(SSH_PRIVATE_KEY_ENV)
    if missing:
        raise TaskRefused(f"the environment does not have {', '.join(missing)}. A workflow gets them from GitHub's "
                          f"environment; on your own machine they are in {site.secrets_file} (deploy secrets makes it)")
    return given


def _names(site: Site) -> list[str]:
    """Every secret the site's deployment reads."""
    names = [*site.environment.secret, *(f"{site.portainer}_{half}" for half in ("TOKEN", "GHCR_USER", "GHCR_PASSWORD"))]
    repository = site.environment.repository
    if repository is not None and repository.credential_from:
        names += [f"{repository.credential_from}_USER", f"{repository.credential_from}_PASSWORD"]
    return list(dict.fromkeys(names))
