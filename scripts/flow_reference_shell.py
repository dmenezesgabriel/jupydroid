#!/usr/bin/env python3
"""Resolve the Maestro flow stems a driver runs from its Bash source.

Drivers build flow paths from prefix variables, loops, arrays and small helper calls. This module
resolves those shells before the census decides a flow is orphaned; it owns no filesystem or git
reading. Tests in read_flow_references_test.py exercise it through `references_in`.
"""

from __future__ import annotations

import dataclasses
import fnmatch
import re
import shlex
from collections.abc import Sequence

FLOW_SUFFIXES = (".yaml", ".yml")
FLOW_PATH = re.compile(r"^([^/$]+)\.ya?ml$")
VARIABLE = re.compile(r"\$(?:\{([^}]*)\}|([A-Za-z_][A-Za-z0-9_]*)|([0-9]))")
ASSIGNMENT = re.compile(
    r"""(?m)(?:^|[;\s])(?:(?:export|local|readonly|declare(?:\s+-[a-zA-Z]+)?)\s+)*"""
    r"""([A-Za-z_][A-Za-z0-9_]*)=(?:"((?:[^"\\]|\\.)*)"|'([^']*)'|([^\s;|&()]+))"""
)
ARRAY = re.compile(
    r"""(?ms)(?:^|[;\s])(?:(?:export|local|readonly|declare(?:\s+-[a-zA-Z]+)?)\s+)*"""
    r"""([A-Za-z_][A-Za-z0-9_]*)=\((.*?)\)"""
)
LOOP = re.compile(r"(?m)\bfor\s+([A-Za-z_][A-Za-z0-9_]*)\s+in\s+([^;\n]+?)(?=;|\n|\bdo\b)")
FUNCTION = re.compile(r"(?m)^[ \t]*(?:function[ \t]+)?([A-Za-z_][A-Za-z0-9_]*)[ \t]*\([ \t]*\)[ \t]*(?:\{|$)")


@dataclasses.dataclass(frozen=True)
class FlowReferences:
    """The flows one driver names, exact stems and boundary prefixes."""

    exact: frozenset[str]
    prefixes: frozenset[str]


@dataclasses.dataclass(frozen=True)
class Census:
    """Tracked flows and drivers, with the orphans each half of the census found."""

    flows: tuple[str, ...]
    orphaned_flows: tuple[str, ...]
    drivers: tuple[str, ...]
    unreferenced_drivers: tuple[str, ...]


def references_in(source: str) -> FlowReferences:
    """Every flow stem [source] runs and every unresolved boundary prefix it builds.

    ```
    references_in('FLOWS="$ROOT/.maestro/a"; run_flow "$FLOWS-part1.yaml" "$E"')
    # FlowReferences(exact=frozenset({'a-part1'}), prefixes=frozenset())
    ```
    """
    code = _code_only(source)
    expanded = _expanded_source(code)
    values = _raw_values(expanded)
    exact: set[str] = set()
    prefixes: set[str] = set()
    for expression in _flow_expressions(expanded, values):
        for resolved in _expand_string(expression, values):
            _classify(resolved, exact, prefixes)
    return FlowReferences(frozenset(exact), frozenset(prefixes))


def _code_only(source: str) -> str:
    lines: list[str] = []
    awaiting: str | None = None
    for line in source.splitlines(keepends=True):
        if awaiting is not None:
            awaiting = None if line.strip() == awaiting else awaiting
            lines.append("\n" if line.endswith("\n") else "")
            continue
        cleaned, awaiting = _clean_line(line)
        lines.append(cleaned)
    return "".join(lines)


def _clean_line(line: str) -> tuple[str, str | None]:
    quote: str | None = None
    heredoc: str | None = None
    index = 0
    while index < len(line):
        char = line[index]
        if quote == "'":
            quote = None if char == "'" else quote
            index += 1
            continue
        if quote == '"':
            if char == "\\":
                index += 2
                continue
            quote = None if char == '"' else quote
            index += 1
            continue
        if char == "\\":
            index += 2
            continue
        if char in ("'", '"'):
            quote = char
            index += 1
            continue
        if char == "#" and _starts_comment(line, index):
            suffix = "\n" if line.endswith("\n") else ""
            return line[:index].rstrip() + suffix, None
        if char == "<" and line.startswith("<<", index) and not _is_here_string(line, index):
            delimiter, after = _heredoc_at(line, index)
            if delimiter is not None:
                heredoc = delimiter
                index = after
                continue
        index += 1
    return line, heredoc


def _starts_comment(line: str, index: int) -> bool:
    if index == 0:
        return True
    return line[index - 1] in " \t\r\n;|&("


def _is_here_string(line: str, index: int) -> bool:
    return line.startswith("<<<", index) or (index > 0 and line[index - 1] == "<")


def _heredoc_at(line: str, index: int) -> tuple[str | None, int]:
    position = index + 2
    if position < len(line) and line[position] == "-":
        position += 1
    while position < len(line) and line[position] in " \t":
        position += 1
    if position >= len(line) or line[position] in "\r\n":
        return None, index + 2
    delimiter: list[str] = []
    while position < len(line) and line[position] not in " \t\r\n;|&<>()":
        char = line[position]
        if char in ("'", '"'):
            closing = line.find(char, position + 1)
            if closing == -1:
                delimiter.append(line[position + 1 :])
                return "".join(delimiter), len(line)
            delimiter.append(line[position + 1 : closing])
            position = closing + 1
            continue
        if char == "\\" and position + 1 < len(line):
            delimiter.append(line[position + 1])
            position += 2
            continue
        delimiter.append(char)
        position += 1
    name = "".join(delimiter)
    return (name if name else None), position


def _expanded_source(code: str) -> str:
    functions = [(name, body) for name, body in _function_bodies(code) if re.search(r"\$[1-9]", body)]
    chunks: list[str] = []
    seen: set[str] = set()
    expanded = code
    for _ in range(4):
        added = False
        for name, body in functions:
            for arguments in _call_arguments(expanded, name):
                chunk = _substitute_positionals(body, arguments)
                if chunk in seen:
                    continue
                seen.add(chunk)
                chunks.append(chunk)
                added = True
        if not added:
            break
        expanded = code + "\n" + "\n".join(chunks)
    return expanded


def _function_bodies(code: str) -> list[tuple[str, str]]:
    bodies: list[tuple[str, str]] = []
    for match in FUNCTION.finditer(code):
        search_from = match.end() - 1 if match.group(0).rstrip().endswith("{") else match.end()
        opening = code.find("{", search_from)
        if opening == -1:
            continue
        closing = _matching_brace(code, opening)
        if closing is None:
            continue
        bodies.append((match.group(1), code[opening + 1 : closing]))
    return bodies


def _matching_brace(text: str, opening: int) -> int | None:
    depth = 0
    quote: str | None = None
    index = opening
    while index < len(text):
        char = text[index]
        if quote is not None:
            if char == "\\" and quote == '"':
                index += 2
                continue
            quote = None if char == quote else quote
            index += 1
            continue
        if char in ("'", '"'):
            quote = char
            index += 1
            continue
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return index
        index += 1
    return None


def _call_arguments(code: str, name: str) -> list[list[str]]:
    pattern = re.compile(rf"(?m)(?:^[ \t]*|(?:then|[;&|])[ \t]*){re.escape(name)}\s+([^\n;|&]+)")
    calls: list[list[str]] = []
    for match in pattern.finditer(code):
        try:
            arguments = shlex.split(match.group(1).strip())
        except ValueError:
            continue
        if arguments:
            calls.append(arguments)
    return calls


def _substitute_positionals(body: str, arguments: Sequence[str]) -> str:
    def replace(match: re.Match[str]) -> str:
        position = int(match.group(1))
        if position <= len(arguments):
            return arguments[position - 1]
        return match.group(0)

    return re.sub(r"\$\{?([1-9])\}?(?![0-9])", replace, body)


def _raw_values(text: str) -> dict[str, set[str]]:
    values: dict[str, set[str]] = {}
    arrays: dict[str, set[str]] = {}
    for match in ARRAY.finditer(text):
        words = _words(match.group(2))
        filtered = {word for word in words if not _dynamic_word(word)}
        arrays.setdefault(match.group(1), set()).update(filtered)
        values.setdefault(match.group(1), set()).update(filtered)
    for match in ASSIGNMENT.finditer(text):
        raw = next(group for group in match.groups()[1:] if group is not None)
        if _dynamic_word(raw):
            continue
        values.setdefault(match.group(1), set()).add(raw)
    for match in LOOP.finditer(text):
        for word in _words(match.group(2)):
            array_name = _array_reference(word)
            if array_name is not None:
                values.setdefault(match.group(1), set()).update(arrays.get(array_name, set()))
                continue
            if not _dynamic_word(word):
                values.setdefault(match.group(1), set()).add(word)
    return values


def _words(text: str) -> list[str]:
    try:
        return shlex.split(text, comments=False, posix=True)
    except ValueError:
        return text.split()


def _dynamic_word(word: str) -> bool:
    return word in ("$@", "$*", "${@}", "${*}") or "$(" in word


def _array_reference(word: str) -> str | None:
    match = re.fullmatch(r"\$\{?([A-Za-z_][A-Za-z0-9_]*)\[@\]\}?", word)
    return match.group(1) if match else None


def _flow_expressions(text: str, values: dict[str, set[str]]) -> list[str]:
    expressions = _direct_expressions(text)
    for name, bases in _base_values(values).items():
        occurrence = re.compile(rf"\$(?:\{{{re.escape(name)}\}}|{re.escape(name)}(?![A-Za-z0-9_]))")
        for match in occurrence.finditer(text):
            suffix, _ = _consume_token(text, match.end())
            for base in bases:
                expressions.append(base + suffix)
    return expressions


def _direct_expressions(text: str) -> list[str]:
    expressions: list[str] = []
    position = 0
    while True:
        found = text.find(".maestro/", position)
        if found == -1:
            return expressions
        token, position = _consume_token(text, found)
        expressions.append(token)


def _consume_token(text: str, start: int) -> tuple[str, int]:
    chars: list[str] = []
    index = start
    while index < len(text):
        char = text[index]
        if char == "$" and index + 1 < len(text):
            nxt = text[index + 1]
            if nxt == "{":
                closing = _matching_brace(text, index + 1)
                if closing is None:
                    break
                chars.append(text[index : closing + 1])
                index = closing + 1
                continue
            if nxt == "(":
                break
            if nxt.isalpha() or nxt == "_":
                end = index + 1
                while end < len(text) and (text[end].isalnum() or text[end] == "_"):
                    end += 1
                chars.append(text[index:end])
                index = end
                continue
            if nxt.isdigit():
                chars.append(text[index : index + 2])
                index += 2
                continue
        if char in "\"'` \t\r\n;|&)(<>,":
            break
        chars.append(char)
        index += 1
    return "".join(chars), index


def _base_values(values: dict[str, set[str]]) -> dict[str, set[str]]:
    bases: dict[str, set[str]] = {}
    for name, raw_values in values.items():
        expanded: set[str] = set()
        for raw in raw_values:
            expanded.update(_expand_string(raw, values, (name,)))
        matching = {item for item in expanded if ".maestro" in item}
        if matching:
            bases[name] = matching
    return bases


def _expand_string(expression: str, values: dict[str, set[str]], stack: tuple[str, ...] = ()) -> set[str]:
    match = VARIABLE.search(expression)
    if match is None:
        return {expression}
    prefix = expression[: match.start()]
    suffix = expression[match.end() :]
    choices = _expansion_choices(match, values, stack)
    expanded_suffixes: set[str] = set()
    for item in choices:
        for rest in _expand_string(suffix, values, stack):
            expanded_suffixes.add(prefix + item + rest)
    return expanded_suffixes


def _expansion_choices(
    match: re.Match[str],
    values: dict[str, set[str]],
    stack: tuple[str, ...],
) -> set[str]:
    if match.group(1) is not None:
        return _braced_choices(match.group(1), match.group(0), values, stack)
    name = match.group(2)
    if name is None:
        return {match.group(0)}
    return _variable_choices(name, match.group(0), values, stack)


def _braced_choices(
    inner: str,
    original: str,
    values: dict[str, set[str]],
    stack: tuple[str, ...],
) -> set[str]:
    plain = re.fullmatch(r"([A-Za-z_][A-Za-z0-9_]*)", inner)
    if plain is not None:
        return _variable_choices(plain.group(1), original, values, stack)
    strip = re.fullmatch(r"([A-Za-z_][A-Za-z0-9_]*)([#%])(.*)", inner, re.DOTALL)
    if strip is not None:
        name, operator, pattern = strip.groups()
        base = _variable_choices(name, original, values, stack)
        if base == {original}:
            return base
        return {_strip_pattern(value, operator, pattern) for value in base}
    default = re.fullmatch(r"([A-Za-z_][A-Za-z0-9_]*):?-(.*)", inner, re.DOTALL)
    if default is not None:
        name, fallback = default.groups()
        if name in values and name not in stack:
            present = _variable_choices(name, original, values, stack)
            if present != {original}:
                return {value for value in present if value}
        return _expand_string(fallback, values, stack)
    return {original}


def _variable_choices(
    name: str,
    original: str,
    values: dict[str, set[str]],
    stack: tuple[str, ...],
) -> set[str]:
    if name not in values or name in stack:
        return {original}
    choices: set[str] = set()
    for raw in values[name]:
        choices.update(_expand_string(raw, values, (*stack, name)))
    return choices


def _strip_pattern(value: str, operator: str, pattern: str) -> str:
    if operator == "#":
        for index in range(len(value) + 1):
            if fnmatch.fnmatchcase(value[:index], pattern):
                return value[index:]
        return value
    for index in range(len(value), -1, -1):
        if fnmatch.fnmatchcase(value[index:], pattern):
            return value[:index]
    return value


def _classify(expression: str, exact: set[str], prefixes: set[str]) -> None:
    found = expression.find(".maestro/")
    if found == -1:
        return
    relative = expression[found + len(".maestro/") :]
    if relative.startswith("fixtures/") or "$ROOT" in relative:
        return
    if "$" in relative or "{" in relative:
        prefix = relative.split("$", 1)[0]
        if prefix and "/" not in prefix:
            prefixes.add(prefix)
        return
    match = FLOW_PATH.fullmatch(relative)
    if match is not None:
        exact.add(match.group(1))


def prefix_covers(stem: str, prefix: str) -> bool:
    if stem == prefix:
        return True
    if not stem.startswith(prefix):
        return False
    if prefix.endswith(("-", "_", ".")):
        return True
    return stem[len(prefix)] in "-_."
