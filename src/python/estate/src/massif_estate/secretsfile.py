"""The site's secrets file: random values where any will do, `?` where a person has to know."""
from __future__ import annotations

import secrets

from simplon.kernel import log
from simplon.manifest.context import TaskRefused

from massif_estate import values
from massif_estate.site import Site


def random_value() -> str:
    return secrets.token_hex(24)


def write(site: Site) -> None:
    generate = site.settings.generate
    if unknown := [name for name in generate if name not in site.known_secrets]:
        raise TaskRefused(f"`estate: generate:` names {', '.join(unknown)}, which no environment lists under `secret:`")
    own = site.environment.secret
    asked = [name for name in own if name not in generate]
    asked += [f"{site.portainer}_{half}" for half in ("TOKEN", "GHCR_USER", "GHCR_PASSWORD")]
    repository = site.environment.repository
    if repository is not None and repository.credential_from:
        asked += [f"{repository.credential_from}_USER", f"{repository.credential_from}_PASSWORD"]
    values.write_private(site.secrets_file, [
        f"# Secrets of {site.path}. Never commit. Keep a copy in your password manager.",
        *(f"{name}={random_value()}" for name in generate if name in own),
        "# From here on yours to fill in: replace every ?",
        *(f"{name}=?" for name in dict.fromkeys(asked)),
    ])
    log.ok(f"written: {site.secrets_file}. Fill in every ? there")
