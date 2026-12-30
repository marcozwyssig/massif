import socket
import subprocess

import pytest
from conftest import CERTIFICATE
from simplon.manifest.context import TaskRefused

from massif_estate import commands

FILLED = "".join(f"{name}=filled-in\n" for name in (
    "ACME_DB_PASSWORD", "ACME_ADMIN_PASSWORD", "ACME_DNS_TOKEN", "BOX_A_TOKEN", "BOX_A_GHCR_USER", "BOX_A_GHCR_PASSWORD",
    "ESTATE_USER", "ESTATE_PASSWORD"))


def git(estate, *words):
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example", *words], cwd=estate.root, check=True,
                   capture_output=True)


@pytest.fixture
def pushed(estate, server):
    """A site that is ready: values filled in, certificate pinned, the stack's directory pushed to main."""
    estate.secrets.parent.mkdir(parents=True)
    estate.secrets.write_text(FILLED)
    estate.secrets.chmod(0o600)
    (estate.site / "portainer.pem").write_text(CERTIFICATE.read_text())
    stack = estate.root / "deploy/stack"
    stack.mkdir()
    (stack / "compose.yml").write_text("services: {}\n")
    (stack / "helper.py").write_text("one = 1\n")
    (stack / "VERSION").write_text("v1.2.0\n")
    remote = estate.root.parent / "remote.git"
    subprocess.run(["git", "init", "-q", "--bare", "-b", "main", str(remote)], check=True)
    git(estate, "init", "-q", "-b", "main")
    git(estate, "remote", "add", "origin", str(remote))
    git(estate, "add", "deploy")
    git(estate, "commit", "-qm", "stack")
    git(estate, "push", "-q", "origin", "main")
    return estate


def test_up_hands_simplon_the_version_and_the_values(pushed):
    assert commands.stack("up") == 0
    call, = pushed.calls()
    assert call["argv"] == ["prod-north-1", "deploy", "up", "--version", "v1.2.0"]
    assert call["env"]["ACME_NAME"] == "acme.example" and call["env"]["ACME_DB_PASSWORD"] == "filled-in"


def test_portainer_is_reachable_and_trusted_while_simplon_runs(pushed, monkeypatch):
    monkeypatch.setenv("LAUNCHER_ASKS_PORTAINER", "1")
    assert commands.stack("version") == 0
    assert pushed.calls()[0]["portainer"] == "trusted"


def test_the_systems_authorities_stay_known(pushed, monkeypatch, tmp_path):
    system = tmp_path / "system.pem"
    system.write_text("# the system's list\n")
    monkeypatch.setenv("SSL_CERT_FILE", str(system))
    commands.stack("version")
    assert pushed.calls()[0]["authorities"] == "# the system's list\n" + CERTIFICATE.read_text()


@pytest.mark.parametrize("action", ["down", "stop", "start", "version"])
def test_the_other_actions_need_no_push_and_no_version(pushed, action):
    (pushed.root / "deploy/stack/compose.yml").write_text("services: { changed: {} }\n")
    commands.stack(action)
    assert pushed.calls()[0]["argv"] == ["prod-north-1", "deploy", action]


def test_a_taken_port_stops_the_command(pushed, server):
    with socket.create_server(("127.0.0.1", server.local_port)), pytest.raises(TaskRefused, match=f"{server.local_port}.*in use"):
        commands.stack("version")
    assert pushed.calls() == []


def test_the_tunnel_is_gone_afterwards(pushed, server):
    commands.stack("version")
    with pytest.raises(OSError):
        socket.create_connection(("127.0.0.1", server.local_port), timeout=1)


def test_an_unknown_action_is_refused(pushed):
    with pytest.raises(TaskRefused, match="up, down, stop, start, version"):
        commands.stack("destroy")
    assert pushed.calls() == []


@pytest.mark.parametrize("change", ["compose.yml", "helper.py", "new-file"])
def test_up_refuses_a_directory_that_is_not_what_is_pushed(pushed, change):
    (pushed.root / "deploy/stack" / change).write_text("changed\n")
    with pytest.raises(TaskRefused, match="pushed to main"):
        commands.stack("up")
    assert pushed.calls() == []


def test_up_refuses_a_commit_that_was_not_pushed(pushed):
    (pushed.root / "deploy/stack/helper.py").write_text("two = 2\n")
    git(pushed, "commit", "-qam", "local only")
    with pytest.raises(TaskRefused, match="pushed to main"):
        commands.stack("up")


def test_up_refuses_when_main_moved_on(pushed, tmp_path):
    other = tmp_path / "other"
    subprocess.run(["git", "clone", "-q", str(pushed.root.parent / "remote.git"), str(other)], check=True)
    (other / "deploy/stack/VERSION").write_text("v1.3.0\n")
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example", "commit", "-qam", "next"], cwd=other, check=True)
    subprocess.run(["git", "push", "-q"], cwd=other, check=True)
    with pytest.raises(TaskRefused, match="pushed to main"):
        commands.stack("up")


@pytest.mark.parametrize("text", ["?", "", "--force"])
def test_up_refuses_a_version_that_is_none(pushed, text):
    (pushed.root / "deploy/stack/VERSION").write_text(f"{text}\n")
    with pytest.raises(TaskRefused, match="VERSION"):
        commands.stack("up")


def test_an_open_value_is_named_and_stops(pushed):
    pushed.secrets.write_text(FILLED.replace("ACME_DNS_TOKEN=filled-in", "ACME_DNS_TOKEN=?"))
    with pytest.raises(TaskRefused, match="still open: ACME_DNS_TOKEN"):
        commands.stack("up")
    assert pushed.calls() == []


def test_a_secrets_file_others_can_read_is_refused(pushed):
    pushed.secrets.chmod(0o644)
    with pytest.raises(TaskRefused, match="chmod 600"):
        commands.stack("version")


@pytest.mark.parametrize(("lost", "said"), [("secrets", "deploy secrets"), ("certificate", "deploy host")])
def test_a_missing_file_names_the_command_that_makes_it(pushed, lost, said):
    (pushed.secrets if lost == "secrets" else pushed.site / "portainer.pem").unlink()
    with pytest.raises(TaskRefused, match=said):
        commands.stack("up")


def test_simplons_exit_code_is_the_commands_and_nothing_is_left(pushed, monkeypatch):
    monkeypatch.setenv("LAUNCHER_RC", "5")
    assert commands.stack("down") == 5
    assert not [path for path in pushed.root.rglob("*.pem") if path.name != "portainer.pem"]
