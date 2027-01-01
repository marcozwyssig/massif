"""simplon's own commands, called as functions: the estate's commands carry the same names, so its launcher would start them again."""
from __future__ import annotations

import os
import urllib.request
from collections.abc import Callable, Mapping


def call(command: Callable[..., int], *arguments: object, given: Mapping[str, str], **named: object) -> int:
    """Run one of simplon's commands with `given` in the environment, and take it out again whatever happens."""
    before = dict(os.environ)
    os.environ.update(given)
    _forget_the_authorities()
    try:
        return command(*arguments, **named)
    finally:
        os.environ.clear()
        os.environ.update(before)
        _forget_the_authorities()


def _forget_the_authorities() -> None:
    """Python keeps the list of authorities of its first call. SSL_CERT_FILE counts only for a new one."""
    urllib.request.install_opener(None)
