"""simplon's deploy commands for a site, with its values, through the tunnel, against the pinned certificate."""
from __future__ import annotations

import base64
import os
import re
import ssl
import subprocess
import tempfile
from collections.abc import Callable, Mapping
from pathlib import Path, PurePosixPath
from urllib.parse import urlsplit

from simplon.manifest.context import TaskRefused
from simplon.tasks import deploy

from massif_estate import operator, secretsfile, simplons, ssh
from massif_estate.site import Site

_VERSION = re.compile(r"[A-Za-z0-9][A-Za-z0-9._+-]*")
#: Where systems keep the authorities they know, when Python was built for another place.
_AUTHORITIES = ("/etc/ssl/certs/ca-certificates.crt", "/etc/ssl/cert.pem", "/etc/pki/tls/certs/ca-bundle.crt")


def up(site: Site, asked: str = "") -> int:
    given = _values(site)
    version = _version(site, asked)
    _refuse_what_is_not_pushed(site, given)
    return _through_the_tunnel(site, given, deploy.up, version)


def run(site: Site, command: Callable[..., int], *arguments: object) -> int:
    return _through_the_tunnel(site, _values(site), command, *arguments)


def _values(site: Site) -> dict[str, str]:
    given = {**site.plain_values(), **secretsfile.read(site)}
    if not site.certificate.is_file():
        raise TaskRefused(f"missing: {site.certificate} (deploy host fetches it)")
    return given


def _through_the_tunnel(site: Site, given: dict[str, str], command: Callable[..., int], *arguments: object) -> int:
    with tempfile.TemporaryDirectory(prefix="massif-estate-") as place:
        known = Path(place) / "authorities.pem"
        known.write_text(_system_authorities() + site.certificate.read_text(encoding="utf-8"), encoding="utf-8")
        with ssh.tunnel(site):
            return simplons.call(command, *arguments, given={**given, "SSL_CERT_FILE": str(known)})


def _version(site: Site, asked: str) -> str:
    """The version the repository names. The stack file beside it belongs to that one, so another is refused."""
    file = site.product.root / site.settings.version_file
    version = file.read_text(encoding="utf-8").strip() if file.is_file() else ""
    if not _VERSION.fullmatch(version):
        raise TaskRefused(f"{file} names no version yet: take a release of the product first")
    if asked and asked.removeprefix("v") != version.removeprefix("v"):
        raise TaskRefused(f"{asked!r} was asked for and {file} names {version}. The stack file there belongs to {version}: "
                          "take the other release into the repository first")
    return version


def _refuse_what_is_not_pushed(site: Site, given: Mapping[str, str]) -> None:
    """Portainer clones the repository, so what lies here and not there would not be what is deployed."""
    repository = site.environment.repository
    if repository is None:
        return
    branch = repository.ref.removeprefix("refs/heads/")
    directory = str(PurePosixPath(repository.compose).parent)

    def git(*words: str, **login: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(["git", *words], cwd=site.product.root, capture_output=True, text=True, check=False,
                              env={**os.environ, **login})

    # A person has a login of their own. A workflow's checkout has none left.
    login = {} if operator.has(site.secrets_file) else _login(site, given, git("remote", "get-url", "origin").stdout.strip())
    fetched = git("fetch", "--quiet", "origin", branch, **login)
    if fetched.returncode != 0:
        raise TaskRefused(f"git could not fetch {branch}: {fetched.stderr.strip()}")
    same = git("diff", "--quiet", "FETCH_HEAD", "--", directory).returncode == 0
    if not same or git("ls-files", "--others", "--exclude-standard", "--", directory).stdout:
        raise TaskRefused(f"{directory}/ differs from what is pushed to {branch}, and Portainer deploys what is pushed")


def _login(site: Site, given: Mapping[str, str], origin: str) -> dict[str, str]:
    """What lets git read the repository: the credential Portainer clones it with, for that host alone. It goes through
    git's environment, because every user of the machine can read a command's arguments."""
    nobody_is_asked = {"GIT_TERMINAL_PROMPT": "0"}
    repository = site.environment.repository
    if repository is None or not repository.credential_from:
        return nobody_is_asked
    declared = urlsplit(repository.url if "://" in repository.url else f"https://{repository.url}")
    asked = urlsplit(origin)
    if asked.scheme != "https" or (asked.hostname, asked.port) != (declared.hostname, declared.port):
        return nobody_is_asked
    user, password = (given.get(f"{repository.credential_from}_{half}", "") for half in ("USER", "PASSWORD"))
    basic = base64.b64encode(f"{user}:{password}".encode()).decode()
    host = asked.netloc.rpartition("@")[2]
    return {**nobody_is_asked, "GIT_CONFIG_COUNT": "1", "GIT_CONFIG_KEY_0": f"http.https://{host}/.extraHeader",
            "GIT_CONFIG_VALUE_0": f"Authorization: Basic {basic}"}


def _system_authorities() -> str:
    for known in (os.environ.get("SSL_CERT_FILE"), ssl.get_default_verify_paths().cafile, *_AUTHORITIES):
        if known and Path(known).is_file():
            return Path(known).read_text(encoding="utf-8")
    raise TaskRefused("found no list of known certificate authorities on this machine; name one in SSL_CERT_FILE")
