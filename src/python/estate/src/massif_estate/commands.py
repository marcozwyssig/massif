"""What an estate's manifest names under `impl:`, for example `massif_estate.commands:machine`."""
from __future__ import annotations

from massif_estate import machine as _machine
from massif_estate import secretsfile, site


def machine() -> int:
    """Make the site's machine: key and passwords once, then simplon's `deploy carrier`."""
    return _machine.make(site.selected())


def secrets() -> int:
    """Write the site's secrets file. Never overwrites one."""
    secretsfile.write(site.selected())
    return 0
