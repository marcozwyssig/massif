"""The site's machine over ssh, and only that one: the host key is the one simplon wrote down when it made it."""
from __future__ import annotations

import socket
import ssl
import subprocess
import tempfile
import time
from collections.abc import Iterator
from contextlib import contextmanager
from typing import IO
from urllib.parse import urlsplit

from simplon.manifest.context import TaskRefused

from massif_estate.site import Site

#: ssh itself failed, not the command it was to run there.
_SSH_FAILED = 255
_CONNECT_S = 10
_TUNNEL_S = 20


def _ssh(site: Site, *options: str) -> list[str]:
    host = site.plain_values().get(site.settings.host_from)
    if not host:
        raise TaskRefused(f"{site.settings.host_from} is missing in {site.plain_file}")
    known = site.product.root / "deploy" / "carriers" / f"{site.carrier.name}.known_hosts"
    if not known.is_file():
        raise TaskRefused(f"missing: {known}. simplon writes it when it makes the machine (deploy machine)")
    if not site.ssh_key.is_file():
        raise TaskRefused(f"missing: {site.ssh_key}. Put it back from your password manager")
    settings = {"IdentitiesOnly": "yes", "BatchMode": "yes", "ConnectTimeout": str(_CONNECT_S),
                "StrictHostKeyChecking": "yes", "UserKnownHostsFile": f'"{known}"', "GlobalKnownHostsFile": "/dev/null",
                "HostKeyAlias": site.carrier.name}
    given = [word for name, value in settings.items() for word in ("-o", f"{name}={value}")]
    return ["ssh", "-i", str(site.ssh_key), *given, *options, "--", f"root@{host}"]


def run(site: Site, script: str, given: bytes = b"") -> subprocess.CompletedProcess[bytes]:
    """Run a shell script there, with `given` on its standard input."""
    done = subprocess.run([*_ssh(site), script], input=given, capture_output=True, check=False)
    if done.returncode == _SSH_FAILED:
        raise TaskRefused(f"ssh did not reach the machine: {done.stderr.decode(errors='replace').strip()}")
    return done


def portainer_port(site: Site) -> int:
    name = f"{site.portainer}_URL"
    url = site.plain_values().get(name, "")
    address = urlsplit(url)
    if address.scheme != "https" or address.hostname != "localhost":
        raise TaskRefused(f"{name} in {site.plain_file} has to be https://localhost:<port>: Portainer is reached through "
                          "the tunnel, and its certificate is for localhost")
    return address.port or 443


def portainer_certificate(site: Site) -> str:
    """What Portainer shows there, read through ssh itself. No port of this machine is in between, which somebody else
    here could hold: nothing vouches for this certificate but the way it came."""
    port = portainer_port(site)
    ours, theirs = socket.socketpair()
    with ours, tempfile.TemporaryFile() as said:
        with theirs:
            held = subprocess.Popen(_ssh(site, "-W", f"localhost:{port}"), stdin=theirs.fileno(), stdout=theirs.fileno(), stderr=said)
        ours.settimeout(_TUNNEL_S)
        unproven = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        unproven.check_hostname, unproven.verify_mode = False, ssl.CERT_NONE
        try:
            with unproven.wrap_socket(ours, server_hostname="localhost") as shown:
                certificate = shown.getpeercert(binary_form=True)
        except OSError as failed:
            held.terminate()
            held.wait()
            said.seek(0)
            raise TaskRefused(f"Portainer on the machine showed no certificate ({failed}). "
                              f"{said.read().decode(errors='replace').strip()}") from None
        held.terminate()
        held.wait()
    if not certificate:
        raise TaskRefused("Portainer on the machine showed no certificate")
    return ssl.DER_cert_to_PEM_cert(certificate)


@contextmanager
def tunnel(site: Site) -> Iterator[int]:
    """Portainer on this machine's own port of the same number, until the block ends. Who took the port in between would
    not have the pinned certificate's key, and simplon checks that."""
    port = portainer_port(site)
    with socket.socket() as probe:
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            probe.bind(("127.0.0.1", port))
        except OSError as busy:
            raise TaskRefused(f"port {port} of this machine is in use or not allowed ({busy.strerror}), and the tunnel "
                              "to Portainer needs it") from None
    command = _ssh(site, "-N", "-o", "ExitOnForwardFailure=yes", "-o", "ServerAliveInterval=15",
                   "-L", f"127.0.0.1:{port}:localhost:{port}")
    with tempfile.TemporaryFile() as said:
        # A session of its own: Ctrl-C reaches simplon, which cleans up through this tunnel.
        held = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=said,
                                start_new_session=True)
        try:
            _wait(held, port, said)
            yield port
        finally:
            held.terminate()
            held.wait()


def _wait(held: subprocess.Popen[bytes], port: int, said: IO[bytes]) -> None:
    until = time.monotonic() + _TUNNEL_S
    while time.monotonic() < until:
        if held.poll() is not None:
            said.seek(0)
            raise TaskRefused(f"ssh did not open the tunnel: {said.read().decode(errors='replace').strip()}")
        try:
            socket.create_connection(("127.0.0.1", port), timeout=1).close()
            return
        except OSError:
            time.sleep(0.1)
    raise TaskRefused(f"the tunnel to the machine was not open after {_TUNNEL_S} seconds")
