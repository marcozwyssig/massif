"""The site's machine: its key and passwords, once, and then simplon's `deploy carrier`."""
from __future__ import annotations

import re
import subprocess
from pathlib import Path

import yaml
from simplon.kernel import log
from simplon.manifest.context import TaskRefused
from simplon.tasks import carrier

from massif_estate import operator, simplons, values
from massif_estate.secretsfile import random_value
from massif_estate.site import Site

_TOKEN = re.compile(r"[^@\s!=]+@[^@\s!=]+![^\s!=]+=\S+")


def make(site: Site) -> int:
    machine = site.carrier.proxmox
    if machine is None:
        raise TaskRefused(f"carrier {site.carrier.name} has no `proxmox:`, so there is no machine to make")
    operator.needed("it asks for the Proxmox token, and simplon shows Portainer's token at the end, once")
    plain = site.plain_values()
    if not site.access_file.exists():
        _first_time(site)
    if not site.ssh_key.is_file():
        raise TaskRefused(f"{site.ssh_key} is gone. Put it back from your password manager: the machine knows this key only")
    _declare_public_key(site, machine.ssh_key, _public_half(site.ssh_key))
    access = values.read(site.access_file)
    values.refuse_open(site.access_file, access)
    token = operator.ask("Proxmox API token (user@realm!name=secret)")
    if not _TOKEN.fullmatch(token):
        raise TaskRefused("that is no token of the form user@realm!name=secret")
    return simplons.call(carrier.up, given={
        **plain, **access, f"{machine.token_from}_API_TOKEN": token,
        "SIMPLON_CARRIER_SSH_PRIVATE_KEY": site.ssh_key.read_text(encoding="utf-8")})


def _first_time(site: Site) -> None:
    key = site.ssh_key
    if not key.exists():
        key.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", key.name, "-f", str(key)], check=True)
    values.write_private(site.access_file, [
        f"# The machine of {site.path}. Never commit. Keep a copy of this file and of {key} in your password manager.",
        f"{site.portainer}_PASSWORD={random_value()}",
        f"SIMPLON_STATE_PASSPHRASE={random_value()}",
    ])
    log.ok(f"written: {site.access_file}")


def _public_half(key: Path) -> str:
    told = subprocess.run(["ssh-keygen", "-y", "-P", "", "-f", str(key)], capture_output=True, text=True, check=False)
    if told.returncode != 0:
        raise TaskRefused(f"ssh-keygen cannot read {key}: {told.stderr.strip()}")
    return told.stdout.strip()


def _declare_public_key(site: Site, declared: str, public: str) -> None:
    if declared.split()[:2] == public.split()[:2]:
        return
    if declared not in ("", "?"):
        raise TaskRefused(f"carrier {site.carrier.name} has another public key in {site.product.manifest_path} than "
                          f"{site.ssh_key}. Use the machine that has its key")
    manifest = site.product.manifest_path
    text = manifest.read_text(encoding="utf-8")
    place = _place_of(text, "carriers", site.carrier.name, "proxmox", "ssh_key") if manifest.suffix in (".yaml", ".yml") else None
    if place is None:
        raise TaskRefused(f'put this into {manifest}, at the carrier {site.carrier.name}: ssh_key = "{public}"')
    manifest.write_text(f'{text[:place[0]]}"{public}"{text[place[1]:]}', encoding="utf-8")
    log.ok(f"the public key is in {manifest} now: commit it with the rest")


def _place_of(text: str, *path: str) -> tuple[int, int] | None:
    """Where the value at `path` stands in the YAML text, so that everything around it stays as it is."""
    node = yaml.compose(text, Loader=yaml.SafeLoader)
    for name in path:
        if not isinstance(node, yaml.MappingNode):
            return None
        node = next((value for key, value in node.value if key.value == name), None)
    return (node.start_mark.index, node.end_mark.index) if isinstance(node, yaml.ScalarNode) else None
