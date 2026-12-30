"""An estate as an operator has it: a manifest, a site, and a launcher that writes down how it was called."""
import json
import os
from pathlib import Path

import pytest
from simplon.manifest import context

MANIFEST = """\
product: acme
words: 2
carriers:
  box-a:   # the first machine
    proxmox:
      endpoint: "https://192.0.2.10:8006"
      token_from: HYPER
      node: node-1
      kind: lxc
      template: "local:vztmpl/debian.tar.zst"
      storage: local
      ssh_key: "?"     # written by the machine command
    portainer: { url_from: BOX_A }
  box-b:
    proxmox: { endpoint: "https://192.0.2.10:8006", token_from: HYPER, node: node-1, kind: lxc, template: t, storage: s, ssh_key: "?" }
    portainer: { url_from: BOX_B }
estate:
  sites: deploy
  secrets: SECRETS
  ssh_key: KEYS/acme-carrier
  host_from: SITE_HOST
  unseal_key_from: ACME_UNSEAL_KEY_FILE
  version_file: deploy/stack/VERSION
  generate: [ACME_DB_PASSWORD, ACME_ADMIN_PASSWORD]
cd:
  default: prod-north-1
  environments:
    prod:
      backend: portainer
      stack: acme
      repository: { url: github.com/acme/estate, compose: deploy/stack/compose.yml, credential_from: ESTATE }
      required: [ACME_NAME, ACME_DB_PASSWORD, ACME_ADMIN_PASSWORD, ACME_DNS_TOKEN]
      secret: [ACME_DB_PASSWORD, ACME_ADMIN_PASSWORD, ACME_DNS_TOKEN]
      sites:
        north-1: { carrier: box-a }
        south: { carrier: box-b }
"""

LAUNCHER = """\
#!/usr/bin/env python3
import json, os, sys
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "calls.jsonl"), "a") as out:
    out.write(json.dumps({"argv": sys.argv[1:], "env": dict(os.environ), "cwd": os.getcwd()}) + "\\n")
sys.exit(int(os.environ.get("LAUNCHER_RC", "0")))
"""


class Estate:
    def __init__(self, root: Path, private: Path) -> None:
        self.root, self.private = root, private
        self.manifest = root / "acme.yaml"
        self.site = root / "deploy/prod/north-1"
        self.plain = self.site / "site.env"
        self.secrets = private / "secrets/prod/north-1.env"
        self.access = private / "secrets/prod/north-1-carrier.env"
        self.key = private / "keys/acme-carrier"

    def calls(self) -> list[dict]:
        record = self.root / "calls.jsonl"
        return [json.loads(line) for line in record.read_text().splitlines()] if record.exists() else []


@pytest.fixture
def estate(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Estate:
    held = Estate(tmp_path / "estate", tmp_path / "private")
    held.site.mkdir(parents=True)
    held.private.mkdir()
    held.manifest.write_text(MANIFEST.replace("SECRETS", str(held.private / "secrets"))
                             .replace("KEYS", str(held.private / "keys")))
    held.plain.write_text("ACME_NAME=acme.example   # what people type\nSITE_HOST=box-a.example\n"
                          "ACME_UNSEAL_KEY_FILE=/srv/acme/unseal.key\n")
    launcher = held.root / "acme.sh"
    launcher.write_text(LAUNCHER)
    launcher.chmod(0o755)
    monkeypatch.setenv("DELIVERY_ROUTE", "venv")
    monkeypatch.setenv(context.ENVIRONMENT_ENV, "prod-north-1")
    before = context._CURRENT if hasattr(context, "_CURRENT") else None
    context.set_current(context.ProductContext("acme", held.root, held.manifest))
    monkeypatch.chdir(tmp_path)
    yield held
    if before is not None:
        context.set_current(before)


@pytest.fixture
def terminal(monkeypatch: pytest.MonkeyPatch) -> list[str]:
    """A person at a terminal. Put the answers into the list; each is given once."""
    answers: list[str] = []
    monkeypatch.setattr("massif_estate.operator.at_a_terminal", lambda: True)
    monkeypatch.setattr("getpass.getpass", lambda prompt="": answers.pop(0))
    return answers


def mode(path: Path) -> int:
    return os.stat(path).st_mode & 0o777
