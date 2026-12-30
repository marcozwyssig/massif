"""What a new machine needs once: the key OpenBao opens itself with, and Portainer's certificate in the repository."""
from __future__ import annotations

import base64
import binascii
import os
import shlex
import ssl

from simplon.kernel import log
from simplon.manifest.context import TaskRefused

from massif_estate import operator, ssh
from massif_estate.site import Site

#: OpenBao's static seal takes exactly this many bytes, and its container runs as this user.
KEY_BYTES = 32
OWNER = "100:1000"

_PLACE_AND_SHOW = """set -eu; umask 077
file={file}
if [ ! -s "$file" ]; then
  install -d -m 0755 "$(dirname "$file")"
  base64 -d > "$file.new"
  [ "$(wc -c < "$file.new")" -eq {size} ] || {{ rm -f "$file.new"; echo "the key did not arrive" >&2; exit 1; }}
  chown {owner} "$file.new"; chmod 0400 "$file.new"; mv "$file.new" "$file"
fi
[ "$(wc -c < "$file")" -eq {size} ] || {{ echo "$file is no key of {size} bytes" >&2; exit 1; }}
base64 < "$file"
"""


def prepare(site: Site) -> None:
    operator.needed("it shows OpenBao's key")
    name = site.settings.unseal_key_from
    file = site.plain_values().get(name, "")
    if not file.startswith("/"):
        raise TaskRefused(f"{name} in {site.plain_file} has to be the key's full path on the machine")
    pinned = site.certificate
    there = ssh.run(site, f"[ -s {shlex.quote(file)} ]").returncode == 0
    made_anew = not there and pinned.is_file()
    key = _kept_key() if made_anew else os.urandom(KEY_BYTES)
    done = ssh.run(site, _PLACE_AND_SHOW.format(file=shlex.quote(file), size=KEY_BYTES, owner=OWNER),
                   given=b"" if there else base64.b64encode(key))
    if done.returncode != 0:
        raise TaskRefused(f"the machine refused: {done.stderr.decode(errors='replace').strip()}")
    if made_anew:
        pinned.unlink()   # only now: until the key is back, this file says that there was one
    print("OpenBao's key. Keep it in your password manager: without it neither its data nor a backup opens.")
    print(done.stdout.decode().replace("\n", ""))
    if not pinned.is_file():
        with ssh.tunnel(site) as port:
            pinned.write_text(ssl.get_server_certificate(("127.0.0.1", port), timeout=20), encoding="utf-8")
        log.ok(f"Portainer's certificate is in {pinned} now: commit it, it is not secret")


def _kept_key() -> bytes:
    log.warn("this machine was prepared before, and its key is gone: OpenBao's data and backups open with that key only")
    try:
        key = base64.b64decode(operator.ask("The key from your password manager"), validate=True)
    except (binascii.Error, ValueError):
        key = b""
    if len(key) != KEY_BYTES:
        raise TaskRefused(f"that is no key of {KEY_BYTES} bytes")
    return key
