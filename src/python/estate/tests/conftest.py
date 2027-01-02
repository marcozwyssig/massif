"""An estate as an operator has it: a manifest, a site, and a launcher that writes down how it was called."""
import inspect
import os
import pwd
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
from pathlib import Path

import pytest
from simplon.manifest import context
from simplon.tasks import carrier, deploy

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
#!/bin/sh
echo "$@" >> "$(dirname "$0")/started"
"""


class Simplon:
    """Stands for simplon's commands: writes down how each was called, and refuses a call the real one would not take."""

    def __init__(self, monkeypatch: pytest.MonkeyPatch) -> None:
        self.calls: list[dict] = []
        self.rc, self.asks_portainer = 0, False
        for module, name in ((carrier, "up"), *((deploy, name) for name in ("up", "down", "stop", "start", "version"))):
            word = "carrier" if module is carrier else name
            monkeypatch.setattr(module, name, self._instead_of(word, inspect.signature(getattr(module, name))))

    def _instead_of(self, word: str, real: inspect.Signature):
        def called(*arguments, **named) -> int:
            call = {"command": word, "arguments": dict(real.bind(*arguments, **named).arguments), "env": dict(os.environ)}
            if "SSL_CERT_FILE" in os.environ:
                call["authorities"] = Path(os.environ["SSL_CERT_FILE"]).read_text()
            if self.asks_portainer:
                with urllib.request.urlopen(os.environ["BOX_A_URL"], timeout=5) as answer:
                    call["portainer"] = answer.status
            self.calls.append(call)
            return self.rc
        return called


class Estate:
    def __init__(self, root: Path, private: Path) -> None:
        self.root, self.private = root, private
        self.manifest = root / "acme.yaml"
        self.site = root / "deploy/prod/north-1"
        self.plain = self.site / "site.env"
        self.secrets = private / "secrets/prod/north-1.env"
        self.access = private / "secrets/prod/north-1-carrier.env"
        self.key = private / "keys/acme-carrier"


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
    monkeypatch.delenv("GITHUB_ACTIONS", raising=False)   # these tests run in a workflow themselves
    monkeypatch.setenv(context.ENVIRONMENT_ENV, "prod-north-1")
    before = context._CURRENT if hasattr(context, "_CURRENT") else None
    context.set_current(context.ProductContext("acme", held.root, held.manifest))
    monkeypatch.chdir(tmp_path)
    yield held
    if before is not None:
        context.set_current(before)


@pytest.fixture(autouse=True)
def simplon(monkeypatch: pytest.MonkeyPatch) -> Simplon:
    return Simplon(monkeypatch)


@pytest.fixture
def terminal(monkeypatch: pytest.MonkeyPatch) -> list[str]:
    """A person at a terminal. Put the answers into the list; each is given once."""
    answers: list[str] = []
    monkeypatch.setattr("massif_estate.operator.at_a_terminal", lambda: True)
    monkeypatch.setattr("getpass.getpass", lambda prompt="": answers.pop(0))
    return answers


#: Portainer makes such a certificate for itself: for localhost, and nobody else vouches for it.
_MADE = Path(tempfile.mkdtemp(prefix="massif-estate-"))
CERTIFICATE = _MADE / "portainer.pem"
CERTIFICATE_KEY = _MADE / "portainer.key"


@pytest.fixture(scope="session", autouse=True)
def _made():
    subprocess.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
                    "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost", "-days", "2",
                    "-keyout", str(CERTIFICATE_KEY), "-out", str(CERTIFICATE)], check=True, capture_output=True)
    yield
    shutil.rmtree(_MADE)


def free_port() -> int:
    with socket.create_server(("127.0.0.1", 0)) as probe:
        return probe.getsockname()[1]


class Server:
    """The site's machine: a real sshd on this one, run by whoever runs the tests, with a TLS server as Portainer."""

    def __init__(self, estate: Estate, directory: Path) -> None:
        self.estate, self.directory = estate, directory
        self.ssh_port, self.local_port = free_port(), free_port()
        self.unseal_key = directory / "srv/acme/unseal.key"
        self.portainer: socket.socket | None = None
        self.known_hosts = estate.root / "deploy/carriers/box-a.known_hosts"

    def owner_and_mode(self) -> list[str]:
        return [(self.directory / "chown").read_text().split()[0], f"{mode(self.unseal_key):04o}"]

    def pin_another_host_key(self) -> None:
        self.known_hosts.write_text(f"box-a {_new_key(self.directory / 'other')}\n")


def _new_key(at: Path) -> str:
    subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(at)], check=True)
    return " ".join(at.with_name(f"{at.name}.pub").read_text().split()[:2])


def _program(at: Path, text: str) -> None:
    at.parent.mkdir(exist_ok=True)
    at.write_text(text)
    at.chmod(0o755)


@pytest.fixture
def server(estate: Estate, tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    held = Server(estate, tmp_path / "server")
    held.directory.mkdir()
    sshd = shutil.which("sshd", path=f"{os.environ['PATH']}:/usr/sbin:/usr/local/sbin")
    assert sshd, "these tests need sshd (the package openssh-server)"

    held.known_hosts.parent.mkdir(parents=True)
    held.known_hosts.write_text(f"box-a {_new_key(held.directory / 'host_key')}\n")
    estate.key.parent.mkdir()
    (held.directory / "authorized").write_text(_new_key(estate.key) + "\n")
    # Only root may give a file away, and the tests need not be root: `chown` writes down what it was asked.
    _program(held.directory / "remote/chown", f"#!/bin/sh\necho \"$@\" > '{held.directory}/chown'\n")
    (held.directory / "sshd_config").write_text(
        f"ListenAddress 127.0.0.1:{held.ssh_port}\nHostKey {held.directory}/host_key\nPidFile none\n"
        f"AuthorizedKeysFile {held.directory}/authorized\nStrictModes no\nUsePAM no\nPasswordAuthentication no\n"
        f"PermitRootLogin prohibit-password\nSetEnv PATH={held.directory}/remote:/usr/bin:/bin\n")

    context_ = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context_.load_cert_chain(CERTIFICATE, CERTIFICATE_KEY)
    portainer = held.portainer = socket.create_server(("127.0.0.1", 0))

    def answer() -> None:
        while True:
            try:
                plain, _ = portainer.accept()
            except OSError:
                return
            try:
                with plain:
                    plain.settimeout(5)
                    with context_.wrap_socket(plain, server_side=True) as held_open:
                        if held_open.recv(4096):
                            held_open.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            except OSError:
                continue
    threading.Thread(target=answer, daemon=True).start()

    # The command says root@box-a.example, port 22, and Portainer's own port. The test's machine is elsewhere.
    user, there = pwd.getpwuid(os.getuid()).pw_name, portainer.getsockname()[1]
    _program(tmp_path / "bin/ssh", f"""#!{sys.executable}
import os, sys
words = [word.replace("localhost:{held.local_port}", "127.0.0.1:{there}") for word in sys.argv[1:]]
os.execv("{shutil.which('ssh')}", ["ssh", "-F", "none", "-p", "{held.ssh_port}", "-l", "{user}", "-o", "HostName=127.0.0.1", *words])
""")
    monkeypatch.setenv("PATH", f"{tmp_path}/bin:{os.environ['PATH']}")
    estate.plain.write_text(estate.plain.read_text().replace("/srv/acme/unseal.key", str(held.unseal_key))
                            + f"BOX_A_URL=https://localhost:{held.local_port}\n")
    daemon = subprocess.Popen([sshd, "-D", "-e", "-f", str(held.directory / "sshd_config")],
                              stderr=(held.directory / "log").open("w"))
    try:
        for _ in range(100):
            try:
                socket.create_connection(("127.0.0.1", held.ssh_port), timeout=1).close()
                break
            except OSError:
                assert daemon.poll() is None, (held.directory / "log").read_text()
                time.sleep(0.05)
        yield held
    finally:
        daemon.terminate()
        daemon.wait(10)
        portainer.close()


def mode(path: Path) -> int:
    return os.stat(path).st_mode & 0o777
