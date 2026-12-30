"""Files of `NAME=value` lines, read as text. No shell runs them, so a value cannot start a program."""
from __future__ import annotations

import os
import re
from collections.abc import Iterable, Mapping
from pathlib import Path

from simplon.manifest.context import TaskRefused

_LINE = re.compile(r"([A-Za-z_][A-Za-z0-9_]*)=(.*)")
_QUOTED = re.compile(r"""(?:'([^']*)'|"([^"]*)")\s*(?:#.*)?""")
#: What a shell would replace. Taken as text it would be another value than the writer means.
_SHELL = ("$(", "${", "`")


class Unreadable(TaskRefused):
    """A line that is not `NAME=value`. Says where it stands and never what it holds: it may be a secret."""


def read(file: Path) -> dict[str, str]:
    """The file's values. A comment after a value, with a space before its `#`, is not part of it."""
    held: dict[str, str] = {}
    for number, line in enumerate(file.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        where = f"{file}, line {number}"
        match = _LINE.fullmatch(line)
        if match is None:
            raise Unreadable(f"{where}: not of the form NAME=value")
        name, text = match.groups()
        if name in held:
            raise Unreadable(f"{where}: {name} stands there twice")
        held[name] = _value(text, f"{where}: the value of {name}")
    return held


def _value(text: str, where: str) -> str:
    literal = False
    if text[:1] in ("'", '"'):
        quoted = _QUOTED.fullmatch(text)
        if quoted is None:
            raise Unreadable(f"{where} opens a quote and does not end with it")
        literal = quoted[1] is not None
        value = quoted[1] if literal else quoted[2]
    else:
        value = re.split(r"(?:^|\s)\s*#", text, maxsplit=1)[0].strip()
    if not literal and any(mark in value for mark in _SHELL):
        raise Unreadable(f"{where} has something only a shell replaces. Write the value itself, in single quotes "
                         "when it really holds these signs")
    return value


def still_open(held: Mapping[str, str]) -> list[str]:
    """The names a person has not filled in yet."""
    return [name for name, value in held.items() if value in ("", "?")]


def refuse_open(file: Path, held: Mapping[str, str]) -> None:
    if names := still_open(held):
        raise TaskRefused(f"{file}: still open: {', '.join(names)}")


def write_private(file: Path, lines: Iterable[str]) -> None:
    """A new file only its owner reads. One that is there is refused, never overwritten."""
    file.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    try:
        handle = os.open(file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        raise TaskRefused(f"{file} is already there, and what runs needs its values") from None
    with os.fdopen(handle, "w", encoding="utf-8") as out:
        out.writelines(f"{line}\n" for line in lines)
