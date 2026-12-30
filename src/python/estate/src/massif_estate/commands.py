"""What an estate's manifest names under `impl:`, for example `massif_estate.commands:machine`."""
from __future__ import annotations

from massif_estate import host as _host
from massif_estate import machine as _machine
from massif_estate import secretsfile, site
from massif_estate import stack as _stack


def machine() -> int:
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


def stack(action: str) -> int:
    """Run simplon's deploy up, down, stop, start or version for the site, through a tunnel to its Portainer."""
    return _stack.run(site.selected(), action)
