"""The host command and the tunnel against a real sshd on this machine, in a directory of the test."""
import base64
import socket

import pytest
from conftest import CERTIFICATE
from simplon.manifest.context import TaskRefused

from massif_estate import commands


@pytest.fixture
def prepared(estate, server, terminal):
    return server


def test_a_new_machine_gets_a_key_that_is_shown_once_and_fits(estate, prepared, capfd):
    assert commands.host() == 0
    key = prepared.unseal_key.read_bytes()
    assert len(key) == 32
    assert base64.b64encode(key).decode() in capfd.readouterr().out
    assert prepared.owner_and_mode() == ["100:1000", "0400"]


def test_the_certificate_comes_through_ssh_and_is_pinned(estate, prepared):
    commands.host()
    assert (estate.site / "portainer.pem").read_text() == CERTIFICATE.read_text()


def test_a_second_run_changes_neither_key_nor_certificate(estate, prepared):
    commands.host()
    held = prepared.unseal_key.read_bytes(), (estate.site / "portainer.pem").read_bytes()
    commands.host()
    assert held == (prepared.unseal_key.read_bytes(), (estate.site / "portainer.pem").read_bytes())


def test_a_machine_made_anew_gets_the_kept_key_back(estate, prepared, terminal):
    commands.host()
    kept = prepared.unseal_key.read_bytes()
    prepared.unseal_key.unlink()
    (estate.site / "portainer.pem").write_text("the certificate of the machine before\n")
    terminal.append(base64.b64encode(kept).decode())
    commands.host()
    assert prepared.unseal_key.read_bytes() == kept
    assert (estate.site / "portainer.pem").read_text() == CERTIFICATE.read_text()


@pytest.mark.parametrize("typed", ["", "nonsense", base64.b64encode(b"x" * 31).decode()])
def test_a_wrong_key_changes_nothing_and_is_not_repeated(estate, prepared, terminal, typed):
    pinned = estate.site / "portainer.pem"
    pinned.write_text("before\n")
    terminal.append(typed)
    with pytest.raises(TaskRefused, match="32 bytes") as refused:
        commands.host()
    assert not prepared.unseal_key.exists() and pinned.read_text() == "before\n"
    assert not typed or typed not in str(refused.value)


def test_a_key_of_another_length_on_the_machine_is_refused(estate, prepared):
    prepared.unseal_key.parent.mkdir(parents=True)
    prepared.unseal_key.write_bytes(b"short")
    with pytest.raises(TaskRefused, match="32 bytes"):
        commands.host()
    assert prepared.unseal_key.read_bytes() == b"short"


def test_a_machine_with_another_host_key_is_refused(estate, prepared):
    prepared.pin_another_host_key()
    with pytest.raises(TaskRefused, match="ssh"):
        commands.host()
    assert not prepared.unseal_key.exists()


def test_a_path_with_shell_signs_is_only_a_path(estate, prepared):
    odd = prepared.unseal_key.parent / "a b;touch pwned" / "key"
    estate.plain.write_text(estate.plain.read_text().replace(str(prepared.unseal_key), f"'{odd}'"))
    commands.host()
    assert odd.stat().st_size == 32 and not list(estate.root.parent.rglob("pwned"))


def test_whoever_holds_the_local_port_cannot_hand_over_a_certificate(estate, prepared):
    with socket.create_server(("127.0.0.1", prepared.local_port)):
        commands.host()
    assert (estate.site / "portainer.pem").read_text() == CERTIFICATE.read_text()


def test_a_portainer_that_does_not_answer_leaves_no_certificate(estate, prepared):
    prepared.portainer.shutdown(socket.SHUT_RDWR)
    prepared.portainer.close()
    with pytest.raises(TaskRefused, match="Portainer"):
        commands.host()
    assert not (estate.site / "portainer.pem").exists()


def test_without_a_terminal_no_key_is_made(estate, prepared, monkeypatch):
    monkeypatch.setattr("massif_estate.operator.at_a_terminal", lambda: False)
    with pytest.raises(TaskRefused, match="terminal"):
        commands.host()
    assert not prepared.unseal_key.exists()
