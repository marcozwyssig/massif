"""What an estate's manifest names under `impl:`, for example `massif_estate.commands:carrier`.

A command named like one of simplon's does what the site needs around it and then runs simplon's own.
"""
from __future__ import annotations

from types import SimpleNamespace

from simplon.tasks import deploy

from massif_estate import host as _host
from massif_estate import machine as _machine
from massif_estate import secretsfile, site
from massif_estate import stack as _stack


def carrier() -> int:
    """Make the site's machine: key and passwords once, then simplon's `deploy carrier`."""
    return _machine.make(site.selected())


def secrets() -> int:
    """Write the site's secrets file. Never overwrites one."""
    secretsfile.write(site.selected())
    return 0


def host() -> int:
    """Prepare the site's machine: OpenBao's key, made or put back, and Portainer's certificate."""
    _host.prepare(site.selected())
    return 0


def up(version: str = "") -> int:
    """Deploy the version the repository names, once the stack is what is pushed. Another `version` is refused."""
    return _stack.up(site.selected(), version)


def down() -> int:
    """Remove the site's stack."""
    return _stack.run(site.selected(), deploy.down)


def stop() -> int:
    """Stop the site's stack without removing it."""
    return _stack.run(site.selected(), deploy.stop, _typed("stop"))


def start() -> int:
    """Start the site's stopped stack again."""
    return _stack.run(site.selected(), deploy.start, _typed("start"))


def version() -> int:
    """Print the version the site's stack runs."""
    return _stack.run(site.selected(), deploy.version, _typed("version"))


def _typed(word: str) -> SimpleNamespace:
    """What simplon's `stop`, `start` and `version` take: the command line's context, of which they read these words."""
    return SimpleNamespace(command_path=f"deploy {word}")
