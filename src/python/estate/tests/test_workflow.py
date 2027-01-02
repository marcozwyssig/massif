"""The deploy workflow simplon generates: no terminal, nothing in the home, every secret in the environment."""
import base64
import os
import shutil
import ssl
import subprocess
import threading
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest
from conftest import CERTIFICATE, CERTIFICATE_KEY, mode
from simplon.manifest.context import TaskRefused
from simplon.tasks import deploy
from test_stack import FILLED, git, pushed  # noqa: F401  (a fixture)

from massif_estate import commands

KEY = "SIMPLON_CARRIER_SSH_PRIVATE_KEY"
SECRETS = {line.partition("=")[0]: f"value-of-{line.partition('=')[0]}" for line in FILLED.splitlines()}


@pytest.fixture
def job(pushed, tmp_path, monkeypatch):  # noqa: F811
    """A ready site whose secrets and key are in the environment only, as in the job."""
    for name, value in {**SECRETS, KEY: pushed.key.read_text()}.items():
        monkeypatch.setenv(name, value)
    shutil.rmtree(pushed.secrets.parent)
    shutil.rmtree(pushed.key.parent)
    runner = tmp_path / "runner"
    runner.mkdir()
    monkeypatch.setenv("RUNNER_TEMP", str(runner))
    monkeypatch.setenv("GITHUB_ACTIONS", "true")
    pushed.runner = runner
    return pushed


@pytest.fixture
def operators_files(job):
    """The runner is a machine an operator deploys from too: their files are there, older than what GitHub has."""
    job.secrets.parent.mkdir(parents=True)
    job.secrets.write_text(FILLED)
    job.secrets.chmod(0o600)
    job.key.parent.mkdir()
    job.key.write_text("an older key\n")
    return job


def test_the_environment_counts_in_a_workflow_even_beside_the_operators_files(operators_files, key_files, simplon):
    assert commands.version() == 0
    assert {name: simplon.calls[0]["env"][name] for name in SECRETS} == SECRETS
    (key, _), = key_files
    assert key != operators_files.key


def test_a_secret_only_the_operators_file_has_is_missing_in_a_workflow(operators_files, monkeypatch, simplon):
    monkeypatch.delenv("ACME_DNS_TOKEN")
    monkeypatch.delenv(KEY)
    with pytest.raises(TaskRefused, match=f"ACME_DNS_TOKEN, {KEY}"):
        commands.up()
    assert simplon.calls == []


def test_a_private_repository_is_read_beside_the_operators_files(operators_files, private_repository, simplon):
    assert commands.up() == 0
    assert simplon.calls[0]["command"] == "up"


def test_outside_a_workflow_the_environment_is_enough_without_files(job, monkeypatch, simplon):
    monkeypatch.delenv("GITHUB_ACTIONS")
    assert commands.up() == 0
    assert simplon.calls[0]["env"]["ACME_DB_PASSWORD"] == SECRETS["ACME_DB_PASSWORD"]


@pytest.mark.parametrize("command", ["up", "version"])
def test_it_runs_with_nothing_in_the_home(job, command, simplon):
    simplon.asks_portainer = True
    assert getattr(commands, command)() == 0
    call, = simplon.calls
    assert call["portainer"] == 200
    assert {name: call["env"][name] for name in SECRETS} == SECRETS


def test_every_missing_secret_is_named_and_no_value(job, monkeypatch, simplon):
    monkeypatch.delenv("ACME_DNS_TOKEN")
    monkeypatch.setenv("BOX_A_TOKEN", "")   # what GitHub hands over for a secret that is not set
    monkeypatch.setenv(KEY, "")
    with pytest.raises(TaskRefused) as refused:
        commands.up()
    said = str(refused.value)
    assert "ACME_DNS_TOKEN" in said and "BOX_A_TOKEN" in said and KEY in said and "ACME_DB_PASSWORD" not in said
    assert "value-of" not in said
    assert simplon.calls == []


def test_a_secret_the_manifest_calls_optional_may_be_missing(job, monkeypatch, simplon):
    job.manifest.write_text(job.manifest.read_text().replace(
        "ACME_ADMIN_PASSWORD, ACME_DNS_TOKEN]\n      secret", "ACME_ADMIN_PASSWORD]\n      optional: [ACME_DNS_TOKEN]\n      secret"))
    monkeypatch.delenv("ACME_DNS_TOKEN")
    assert commands.version() == 0
    assert "ACME_DNS_TOKEN" not in simplon.calls[0]["env"]


def test_the_file_counts_when_both_are_there_and_it_is_said(pushed, monkeypatch, simplon, capfd):  # noqa: F811
    monkeypatch.setenv("ACME_DB_PASSWORD", "from-the-environment")
    assert commands.version() == 0
    assert simplon.calls[0]["env"]["ACME_DB_PASSWORD"] == "filled-in"
    said = "".join(capfd.readouterr())
    assert str(pushed.secrets) in said and "ACME_DB_PASSWORD" in said
    assert "from-the-environment" not in said and "filled-in" not in said


@pytest.fixture
def key_files(monkeypatch):
    """Every key file ssh is started with: its path and its mode at that moment."""
    seen, real = [], subprocess.Popen

    def watched(command, *rest, **named):
        if command[0] == "ssh":
            key = Path(command[command.index("-i") + 1])
            seen.append((key, mode(key)))
        return real(command, *rest, **named)
    monkeypatch.setattr(subprocess, "Popen", watched)
    return seen


@pytest.mark.parametrize("fails", [None, TaskRefused("no"), KeyboardInterrupt()])
def test_the_keys_file_is_private_and_gone_afterwards(job, monkeypatch, key_files, fails):
    def end(version):
        if fails:
            raise fails
        return 0
    monkeypatch.setattr(deploy, "up", end)
    if fails:
        with pytest.raises(type(fails)):
            commands.up()
    else:
        commands.up()
    (key, rights), = key_files
    assert rights == 0o600 and key.is_relative_to(job.runner)
    assert list(job.runner.iterdir()) == []


@pytest.mark.parametrize("change", [str.strip, lambda key: key.replace("\n", "\r\n")])
def test_a_key_pasted_without_its_last_line_end_or_from_windows_works(job, monkeypatch, change):
    monkeypatch.setenv(KEY, change(os.environ[KEY]))
    assert commands.version() == 0


def test_a_broken_key_is_not_shown_and_its_file_is_gone(job, monkeypatch, simplon):
    monkeypatch.setenv(KEY, "not-a-key-but-secret")
    with pytest.raises(TaskRefused, match="ssh did not open the tunnel") as refused:
        commands.up()
    assert "not-a-key-but-secret" not in str(refused.value)
    assert simplon.calls == [] and list(job.runner.iterdir()) == []


def test_without_a_key_both_places_are_named(pushed):  # noqa: F811
    pushed.key.unlink()
    with pytest.raises(TaskRefused, match=f"{pushed.key}.*{KEY}"):
        commands.up()


@pytest.fixture
def private_repository(job, monkeypatch):
    """The estate's repository behind https, for whoever has the credential Portainer clones it with."""
    remote = job.root.parent / "remote.git"
    subprocess.run(["git", "update-server-info"], cwd=remote, check=True)
    wanted = "Basic " + base64.b64encode(f"{SECRETS['ESTATE_USER']}:{SECRETS['ESTATE_PASSWORD']}".encode()).decode()
    asked = []

    class Private(SimpleHTTPRequestHandler):
        def do_GET(self):
            asked.append(self.headers.get("Authorization"))
            if asked[-1] == wanted:
                return super().do_GET()
            self.send_response(401)
            self.send_header("WWW-Authenticate", 'Basic realm="estate"')
            self.send_header("Content-Length", "0")
            self.end_headers()

        def log_message(self, *_):
            pass
    server = ThreadingHTTPServer(("127.0.0.1", 0), partial(Private, directory=str(remote.parent)))
    shown = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    shown.load_cert_chain(CERTIFICATE, CERTIFICATE_KEY)
    server.socket = shown.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    host = f"localhost:{server.server_port}"
    git(job, "remote", "set-url", "origin", f"https://{host}/remote.git")
    job.manifest.write_text(job.manifest.read_text().replace("github.com/acme/estate", f"{host}/remote"))
    monkeypatch.setenv("GIT_SSL_CAINFO", str(CERTIFICATE))
    job.asked = asked
    yield job
    server.shutdown()
    server.server_close()


def test_a_private_repository_is_read_with_portainers_credential(private_repository, simplon):
    assert commands.up() == 0
    assert simplon.calls[0]["command"] == "up"
    assert "AUTHORIZATION" not in (private_repository.root / ".git/config").read_text().upper()


def test_a_refused_credential_is_not_shown_and_nobody_is_asked(private_repository, monkeypatch, simplon):
    monkeypatch.setenv("ESTATE_PASSWORD", "expired-secret")
    with pytest.raises(TaskRefused, match="git could not fetch main") as refused:
        commands.up()
    assert "expired-secret" not in str(refused.value)
    assert simplon.calls == []


def test_the_credential_goes_to_no_other_host(private_repository):
    private_repository.manifest.write_text(private_repository.manifest.read_text().replace("url: localhost", "url: elsewhere.example"))
    with pytest.raises(TaskRefused, match="git could not fetch"):
        commands.up()
    assert set(private_repository.asked) == {None}
