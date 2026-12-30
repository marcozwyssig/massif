"""The person at the terminal, and what is only for their eyes."""
from __future__ import annotations

import getpass
import sys

from simplon.manifest.context import TaskRefused


def at_a_terminal() -> bool:
    return sys.stdin.isatty() and sys.stdout.isatty()


def needed(why: str) -> None:
    if not at_a_terminal():
        raise TaskRefused(f"run this in a terminal of your own: {why}")


def ask(question: str) -> str:
    """An answer that is not shown while it is typed."""
    return getpass.getpass(f"{question}, not shown: ").strip()
