import subprocess

import pytest
import yaml
from conftest import mode
from simplon.manifest.context import TaskRefused

from massif_estate import commands, values

TOKEN = "root@pam!estate=11111111-2222-3333-4444-555555555555"


def key_of(estate, carrier="box-a"):
    return yaml.safe_load(estate.manifest.read_text())["carriers"][carrier]["proxmox"]["ssh_key"]


def test_the_first_run_makes_key_and_passwords_and_starts_simplon(estate, terminal):
    terminal.append(TOKEN)
    assert commands.machine() == 0
    call, = estate.calls()
    held = values.read(estate.access)
    assert call["argv"] == ["prod-north-1", "deploy", "carrier"] and call["cwd"] == str(estate.root)
    assert call["env"]["HYPER_API_TOKEN"] == TOKEN
    assert call["env"]["SIMPLON_CARRIER_SSH_PRIVATE_KEY"] == estate.key.read_text()
    assert call["env"]["BOX_A_PASSWORD"] == held["BOX_A_PASSWORD"] and len(held["BOX_A_PASSWORD"]) == 48
    assert call["env"]["SIMPLON_STATE_PASSPHRASE"] == held["SIMPLON_STATE_PASSPHRASE"]
    assert call["env"]["ACME_NAME"] == "acme.example"
    assert mode(estate.access) == mode(estate.key) == 0o600


def test_the_public_key_goes_to_its_own_carrier_and_nothing_else_changes(estate, terminal):
    terminal.append(TOKEN)
    before = estate.manifest.read_text()
    commands.machine()
    assert key_of(estate).startswith("ssh-ed25519 ") and key_of(estate, "box-b") == "?"
    assert estate.manifest.read_text().replace(f'"{key_of(estate)}"', '"?"', 1) == before


def test_the_token_is_neither_shown_nor_kept_nor_an_argument(estate, terminal, capfd):
    terminal.append(TOKEN)
    commands.machine()
    assert TOKEN not in "".join(capfd.readouterr())
    assert not [f for f in estate.private.rglob("*") if f.is_file() and TOKEN in f.read_text()]
    assert TOKEN not in " ".join(estate.calls()[0]["argv"])


def test_a_second_run_changes_no_key_and_no_password(estate, terminal):
    terminal.extend([TOKEN, TOKEN])
    commands.machine()
    held = (estate.access.read_text(), estate.key.read_text(), estate.manifest.read_text())
    commands.machine()
    assert held == (estate.access.read_text(), estate.key.read_text(), estate.manifest.read_text())


def test_a_second_site_uses_the_same_key(estate, terminal, monkeypatch):
    terminal.extend([TOKEN, TOKEN])
    commands.machine()
    south = estate.root / "deploy/prod/south"
    south.mkdir()
    (south / "site.env").write_text("SITE_HOST=box-b.example\n")
    monkeypatch.setenv("DELIVERY_ENVIRONMENT", "prod-south")
    commands.machine()
    assert key_of(estate, "box-b") == key_of(estate, "box-a")


@pytest.mark.parametrize("token", ["", "secret-only", "root@pam=x", "root@pam!name", "root@pam!name= x"])
def test_a_token_of_another_form_stops_before_simplon_and_is_not_repeated(estate, terminal, token):
    terminal.append(token)
    with pytest.raises(TaskRefused, match="user@realm!name=secret") as refused:
        commands.machine()
    assert estate.calls() == [] and (not token or token not in str(refused.value))


def test_another_key_in_the_manifest_stops_before_the_token_is_asked(estate, terminal):
    other = estate.private / "other"
    subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(other)], check=True)
    estate.manifest.write_text(estate.manifest.read_text().replace(
        'ssh_key: "?"     #', f'ssh_key: "{other.with_suffix(".pub").read_text().strip()}"     #'))
    with pytest.raises(TaskRefused, match="another public key"):
        commands.machine()
    assert estate.calls() == []


def test_a_lost_key_is_not_replaced_in_silence(estate, terminal):
    terminal.append(TOKEN)
    commands.machine()
    estate.key.unlink()
    with pytest.raises(TaskRefused, match="password manager"):
        commands.machine()
    assert not estate.key.exists()


def test_without_a_terminal_nothing_is_made(estate, monkeypatch):
    monkeypatch.setattr("massif_estate.operator.at_a_terminal", lambda: False)
    with pytest.raises(TaskRefused, match="terminal"):
        commands.machine()
    assert not estate.access.exists() and not estate.key.exists()


def test_simplons_exit_code_is_the_commands(estate, terminal, monkeypatch):
    terminal.append(TOKEN)
    monkeypatch.setenv("LAUNCHER_RC", "7")
    assert commands.machine() == 7
