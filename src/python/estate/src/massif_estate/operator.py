"""The person at the terminal, and what is only for their eyes."""
from __future__ import annotations

import getpass
import os
import sys
from pathlib import Path

from simplon.manifest.context import TaskRefused


def at_a_terminal() -> bool:
    return sys.stdin.isatty() and sys.stdout.isatty()


def has(file: Path) -> bool:
    """Whether the operator's `file` is there and counts. In a workflow none does: the runner may be a machine they also
    deploy from, and what GitHub's environment holds is what was approved."""
    return os.environ.get("GITHUB_ACTIONS") != "true" and file.is_file()


def needed(why: str) -> None:
    if not at_a_terminal():
        raise TaskRefused(f"run this in a terminal of your own: {why}")


def ask(question: str) -> str:
    """An answer that is not shown while it is typed."""
    return getpass.getpass(f"{question}, not shown: ").strip()
