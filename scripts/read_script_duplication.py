#!/usr/bin/env python3
"""Duplicated shell function names and bodies in `scripts/**/*.sh`, per file and line.

**Why this exists.** The working agreement wants one copy of each helper, while the drivers and
flow scripts carry many copies of `fail`, `capture`, `rotate_to` and their neighbours. A copy that
drifts is a driver that behaves differently from the class it claims to belong to, so this census
names every function defined in two or more tracked shell files, where each copy sits, how many
lines the copies take, and whether their bodies still agree.

**A measurement, not a gate** (ADR-0122): nothing fails on its output. The number a consolidation
commit quotes is this command's.

A function is a top-level definition in the forms `name() { ... }`, `name()\\n{ ... }`,
`function name { ... }` and `function name() { ... }`. Braces inside quotes, comments and heredoc
bodies are not structural. Two definitions are compared by the stripped text between their braces
and counted as duplicates when they share a name and at least one other file defines it too.

```sh
uv run --locked python scripts/read_script_duplication.py
uv run --locked python scripts/read_script_duplication.py scripts/a.sh scripts/b.sh
```

Tests in read_script_duplication_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import re
import subprocess
import sys
from collections.abc import Sequence
from pathlib import Path
from typing import TextIO

from git_environment import environment_without_git

REPO = Path(__file__).resolve().parent.parent

FUNCTION_HEADER = re.compile(
    r"^\s*(?:function\s+(?P<keyword>[A-Za-z_][A-Za-z0-9_]*)(?:\s*\(\s*\))?|"
    r"(?P<plain>[A-Za-z_][A-Za-z0-9_]*)\s*\(\s*\))\s*"
    r"(?P<brace>\{.*|\s*)$"
)


@dataclasses.dataclass(frozen=True)
class ShellFunction:
    """One top-level shell function definition, at the file and lines it spans."""

    file: str
    name: str
    start_line: int
    end_line: int
    body: str

    @property
    def line_count(self) -> int:
        return self.end_line - self.start_line + 1


@dataclasses.dataclass(frozen=True)
class Duplicate:
    """One function name defined in two or more files, with every copy and its line budget."""

    name: str
    copies: tuple[ShellFunction, ...]

    @property
    def line_count(self) -> int:
        return sum(copy.line_count for copy in self.copies)

    @property
    def identical(self) -> bool:
        return len({copy.body for copy in self.copies}) == 1


def functions_in(source: str, file: str) -> list[ShellFunction]:
    """Every top-level function [source] defines, in file order, labelled as [file].

    ```
    functions_in("one() { :; }\\n", "x.sh")  # [ShellFunction(file="x.sh", ..., name="one")]
    ```
    """
    masked = _masked_code(source)
    original_lines = source.splitlines(keepends=True)
    masked_lines = masked.splitlines(keepends=True)
    offsets = _line_offsets(original_lines)
    functions: list[ShellFunction] = []
    line_index = 0
    while line_index < len(masked_lines):
        found, next_index = _function_from(masked_lines, line_index, masked, offsets, source, file)
        if found is not None:
            functions.append(found)
        line_index = next_index
    return functions


def duplicates_in(paths: Sequence[Path], root: Path) -> list[Duplicate]:
    """Names defined in two or more of [paths], sorted by name and copy location."""
    by_name: dict[str, list[ShellFunction]] = {}
    for path in paths:
        for function in functions_in(path.read_text(encoding="utf-8"), _label(path, root)):
            by_name.setdefault(function.name, []).append(function)
    duplicates: list[Duplicate] = []
    for name in sorted(by_name):
        copies = tuple(sorted(by_name[name], key=lambda copy: (copy.file, copy.start_line)))
        if len({copy.file for copy in copies}) >= 2:
            duplicates.append(Duplicate(name, copies))
    return duplicates


def tracked_shell_files(root: Path) -> list[Path]:
    """Every tracked `.sh` file under `scripts/` in [root], relative to it."""
    listing = subprocess.run(
        ["git", "ls-files", "-z", "scripts"],
        cwd=root,
        capture_output=True,
        text=True,
        check=True,
        env=environment_without_git(),
    )
    names = [name for name in listing.stdout.split("\0") if name.endswith(".sh")]
    return sorted(Path(name) for name in names)


def render(duplicates: Sequence[Duplicate]) -> str:
    """The printable census: summary counts, then each duplicated name and every copy."""
    copies = sum(len(duplicate.copies) for duplicate in duplicates)
    lines = sum(duplicate.line_count for duplicate in duplicates)
    identical = sum(1 for duplicate in duplicates if duplicate.identical)
    rows = [
        "shell function duplication",
        f"names over 2+ files: {len(duplicates)}",
        f"copies: {copies}",
        f"lines in copies: {lines}",
        f"identical bodies: {identical}",
        f"divergent bodies: {len(duplicates) - identical}",
    ]
    for duplicate in duplicates:
        rows.append("")
        rows.extend(_render_duplicate(duplicate))
    return "\n".join(rows) + "\n"


def run(root: Path, out: TextIO, errors: TextIO, paths: Sequence[Path] | None = None) -> int:
    """Print the census for [paths], or for tracked shell files when [paths] is None."""
    selected = tracked_shell_files(root) if paths is None else list(paths)
    if not selected:
        errors.write(f"no shell files to read under {root}; expected tracked scripts/**/*.sh or explicit paths\n")
        return 1
    try:
        duplicates = duplicates_in(selected, root)
    except (OSError, ValueError) as failure:
        errors.write(f"{failure}\n")
        return 1
    out.write(render(duplicates))
    return 0


def main(arguments: Sequence[str] | None = None) -> int:
    """Run the census from the command line."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", type=Path, default=REPO, help="repository root (default: this checkout)")
    parser.add_argument("paths", nargs="*", type=Path, help="shell scripts to read instead of tracked ones")
    parsed = parser.parse_args(arguments)
    selected = [path if path.is_absolute() else parsed.repo / path for path in parsed.paths] or None
    return run(parsed.repo, sys.stdout, sys.stderr, selected)


def _function_from(
    masked_lines: list[str],
    line_index: int,
    masked: str,
    offsets: list[int],
    source: str,
    file: str,
) -> tuple[ShellFunction | None, int]:
    match = FUNCTION_HEADER.match(masked_lines[line_index].rstrip("\r\n"))
    if match is None:
        return None, line_index + 1
    name = match.group("keyword") or match.group("plain")
    brace_line = line_index if match.group("brace") else _next_brace_line(masked_lines, line_index + 1)
    if brace_line is None:
        return None, line_index + 1
    opening = offsets[brace_line] + masked_lines[brace_line].find("{")
    closing = _matching_brace(masked, opening)
    if closing is None:
        raise ValueError(f"unclosed function {name!r} in {file} at line {line_index + 1}; expected a matching '}}'")
    end_line = masked.count("\n", 0, closing) + 1
    body = source[opening + 1 : closing].strip()
    return ShellFunction(file, name, line_index + 1, end_line, body), end_line


def _next_brace_line(masked_lines: list[str], start: int) -> int | None:
    for index in range(start, len(masked_lines)):
        stripped = masked_lines[index].strip()
        if stripped:
            return index if stripped.startswith("{") else None
    return None


def _matching_brace(masked: str, opening: int) -> int | None:
    depth = 0
    for index in range(opening, len(masked)):
        char = masked[index]
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return index
    return None


def _line_offsets(lines: list[str]) -> list[int]:
    offsets: list[int] = []
    position = 0
    for line in lines:
        offsets.append(position)
        position += len(line)
    return offsets


def _label(path: Path, root: Path) -> str:
    try:
        return path.relative_to(root).as_posix()
    except ValueError:
        return path.as_posix()


def _render_duplicate(duplicate: Duplicate) -> list[str]:
    agreement = "identical" if duplicate.identical else "divergent"
    head = f"{duplicate.name}: {len(duplicate.copies)} copies, {duplicate.line_count} lines, {agreement}"
    copies = [f"  {copy.file}:{copy.start_line}-{copy.end_line}" for copy in duplicate.copies]
    return [head, *copies]


def _masked_code(source: str) -> str:
    out: list[str] = []
    quote: str | None = None
    pending: list[tuple[str, bool]] = []
    awaiting: tuple[str, bool] | None = None
    for line in source.splitlines(keepends=True):
        if awaiting is not None:
            out.append(_blank(line))
            awaiting = _advance_heredoc(awaiting, line, pending)
            continue
        masked_line, quote, found = _mask_line(line, quote)
        out.append(masked_line)
        pending.extend(found)
        if pending:
            awaiting = pending.pop(0)
    return "".join(out)


def _advance_heredoc(awaiting: tuple[str, bool], line: str, pending: list[tuple[str, bool]]) -> tuple[str, bool] | None:
    delimiter, strips_tabs = awaiting
    content = line.rstrip("\r\n")
    probe = content.lstrip("\t") if strips_tabs else content
    if probe != delimiter:
        return awaiting
    return pending.pop(0) if pending else None


def _mask_line(line: str, quote: str | None) -> tuple[str, str | None, list[tuple[str, bool]]]:
    chars = list(line)
    found: list[tuple[str, bool]] = []
    index = 0
    while index < len(line):
        char = line[index]
        if quote == "'":
            chars[index] = _blank_char(char)
            if char == "'":
                quote = None
            index += 1
            continue
        if quote == '"':
            if char == "\\" and index + 1 < len(line):
                chars[index] = _blank_char(char)
                chars[index + 1] = _blank_char(line[index + 1])
                index += 2
                continue
            chars[index] = _blank_char(char)
            if char == '"':
                quote = None
            index += 1
            continue
        if char == "\\":
            chars[index] = " "
            if index + 1 < len(line):
                chars[index + 1] = _blank_char(line[index + 1])
            index += 2
            continue
        if char == "#" and _starts_comment(line, index):
            for rest in range(index, len(line)):
                chars[rest] = _blank_char(line[rest])
            index = len(line)
            continue
        if char in ("'", '"'):
            quote = char
            chars[index] = " "
            index += 1
            continue
        if char == "<" and line.startswith("<<", index) and not _is_here_string(line, index):
            heredoc, next_index = _heredoc_at(line, index)
            if heredoc is not None:
                found.append(heredoc)
                for pos in range(index, next_index):
                    chars[pos] = _blank_char(line[pos])
                index = next_index
                continue
        index += 1
    return "".join(chars), quote, found


def _is_here_string(line: str, index: int) -> bool:
    return line.startswith("<<<", index) or (index > 0 and line[index - 1] == "<")


def _starts_comment(line: str, index: int) -> bool:
    if index == 0:
        return True
    return line[index - 1] in " \t\r\n;|&("


def _heredoc_at(line: str, index: int) -> tuple[tuple[str, bool] | None, int]:
    position = index + 2
    strips_tabs = False
    if position < len(line) and line[position] == "-":
        strips_tabs = True
        position += 1
    while position < len(line) and line[position] in " \t":
        position += 1
    if position >= len(line) or line[position] in "\r\n":
        return None, index + 2
    delimiter, end = _delimiter_at(line, position)
    if not delimiter:
        return None, index + 2
    return (delimiter, strips_tabs), end


def _delimiter_at(line: str, position: int) -> tuple[str, int]:
    pieces: list[str] = []
    while position < len(line) and line[position] not in " \t\r\n;|&<>()":
        char = line[position]
        if char in ("'", '"'):
            closing = line.find(char, position + 1)
            if closing == -1:
                pieces.append(line[position + 1 :])
                return "".join(pieces), len(line)
            pieces.append(line[position + 1 : closing])
            position = closing + 1
            continue
        if char == "\\" and position + 1 < len(line):
            pieces.append(line[position + 1])
            position += 2
            continue
        pieces.append(char)
        position += 1
    return "".join(pieces), position


def _blank_char(char: str) -> str:
    return char if char in "\r\n" else " "


def _blank(text: str) -> str:
    return "".join(_blank_char(char) for char in text)


if __name__ == "__main__":
    raise SystemExit(main())
