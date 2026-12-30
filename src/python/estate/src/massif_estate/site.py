"""The site a command runs for: what the manifest says about it, and where its files are."""
from __future__ import annotations

import os
import subprocess
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path

from simplon.manifest import context, environments
from simplon.manifest.context import TaskRefused
from simplon.model import carrierspec

from massif_estate import values

SECTION = "estate"


@dataclass(frozen=True)
class Settings:
    """The manifest's `estate:` section."""

    sites: str
    secrets: str
    ssh_key: str
    host_from: str
    unseal_key_from: str
    version_file: str
    generate: tuple[str, ...] = ()


@dataclass(frozen=True)
class Site:
    product: context.ProductContext
    settings: Settings
    environment: environments.Environment
    carrier: carrierspec.Carrier
    #: `<environment>/<site>`, or the environment's name when it has no sites.
    path: str
    #: Every name some environment of the manifest calls secret.
    known_secrets: frozenset[str]

    @property
    def directory(self) -> Path:
        return self.product.root / self.settings.sites / self.path

    @property
    def plain_file(self) -> Path:
        return self.directory / "site.env"

    @property
    def secrets_file(self) -> Path:
        return Path(self.settings.secrets).expanduser() / f"{self.path}.env"

    @property
    def access_file(self) -> Path:
        """What making the machine needs. The deploy never reads it."""
        return Path(self.settings.secrets).expanduser() / f"{self.path}-carrier.env"

    @property
    def certificate(self) -> Path:
        """Portainer's own certificate. That it is there says that the site's machine was prepared once."""
        return self.directory / "portainer.pem"

    @property
    def ssh_key(self) -> Path:
        return Path(self.settings.ssh_key).expanduser()

    @property
    def portainer(self) -> str:
        """The prefix of Portainer's variables."""
        if self.carrier.portainer is None:
            raise TaskRefused(f"carrier {self.carrier.name} has no `portainer:` in {self.product.manifest_path}")
        return self.carrier.portainer.url_from

    def plain_values(self) -> dict[str, str]:
        """The values in the repository. A secret among them is refused: it would be committed."""
        if not self.plain_file.is_file():
            raise TaskRefused(f"missing: {self.plain_file}")
        held = values.read(self.plain_file)
        if misplaced := [name for name in held if name in self.known_secrets]:
            raise TaskRefused(f"{self.plain_file} is in the repository and holds {', '.join(misplaced)}, which the "
                              f"manifest calls secret. Move it to {self.secrets_file}")
        values.refuse_open(self.plain_file, held)
        return held

    def simplon(self, *words: str, given: Mapping[str, str]) -> int:
        """Run simplon's own command for this site, with `given` in its environment and in no argument."""
        launcher = self.product.root / f"{self.product.name}.sh"
        return subprocess.run([str(launcher), self.environment.name, *words], cwd=self.product.root,
                              env={**os.environ, **given}, check=False).returncode


def selected() -> Site:
    """The site of the environment this command was called with."""
    if os.environ.get("DELIVERY_ROUTE") == "inside":
        raise TaskRefused("this command needs your own machine, with your keys and secrets, and simplon runs in a "
                          "container here. Put DELIVERY_ROUTE=venv in front; it needs python3")
    product = context.current()
    data = product.manifest_data()
    matrix = environments.parse_data(data)
    name = os.environ.get(context.ENVIRONMENT_ENV, "").strip() or matrix.default
    environment = matrix.environments.get(name)
    if environment is None:
        raise TaskRefused(f"no environment {name!r} in {product.manifest_path}")
    carrier = carrierspec.declared(data).get(environment.carrier)
    if carrier is None:
        raise TaskRefused(f"environment {name} names no carrier in {product.manifest_path}")
    known = frozenset(secret for one in matrix.environments.values() for secret in one.secret)
    found = Site(product, _settings(data, product.manifest_path), environment, carrier, _path(data, name), known)
    if not found.directory.is_dir():
        raise TaskRefused(f"missing: {found.directory}, the directory of this site")
    return found


def _path(data: Mapping[str, object], name: str) -> str:
    """`<environment>/<site>`, from the manifest: a hyphen may stand in either name."""
    for environment, sites in environments.sites(data).items():
        if name in sites:
            return f"{environment}/{name.removeprefix(f'{environment}-')}"
    return name


def _settings(data: Mapping[str, object], manifest: Path) -> Settings:
    held = data.get(SECTION)
    if not isinstance(held, Mapping):
        raise TaskRefused(f"{manifest} has no section `{SECTION}:`")
    known = list(Settings.__dataclass_fields__)
    if unknown := [str(key) for key in held if key not in known]:
        raise TaskRefused(f"{manifest}: `{SECTION}:` does not know {', '.join(unknown)}; it takes {', '.join(known)}")
    texts = {}
    for key in known:
        if key == "generate":
            continue
        text = held.get(key)
        if not isinstance(text, str) or not text.strip():
            raise TaskRefused(f"{manifest}: `{SECTION}: {key}:` is missing")
        texts[key] = text.strip()
    names = held.get("generate", [])
    if not isinstance(names, list) or not all(isinstance(one, str) for one in names):
        raise TaskRefused(f"{manifest}: `{SECTION}: generate:` is a list of names")
    return Settings(**texts, generate=tuple(names))
