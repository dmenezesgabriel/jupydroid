#!/usr/bin/env python3
"""Records a full-screen TUI's byte stream out of a real pty, so the terminal it drew into can be replayed.

A terminal's bugs are in the bytes a program wrote into a pty, and a program that draws a TUI
cannot be asked to reproduce them politely: it redraws its splash once, at whatever size the pty
happened to have. This runs the command on a pty of its own, copies the outer terminal's size onto
it, passes keystrokes through, and tees every byte the program wrote to the outer terminal and to a
file. Feeding that file back into the app's emulator at the recorded size is the replay.

The outer terminal is the one the process was started on (`/dev/pts/N`, under proot the Space's
terminal), and it is put in raw mode so the app's own echo and line editing do not interleave with
the program's frames; it is restored on every exit, including `timeout`'s TERM.

    python3 record_terminal_stream.py stream.bin --size size.txt -- opencode

The size file holds one line, `columns=<n> rows=<m>`, because the same grid is what makes a replay
comparable: a frame drawn at 77 columns and replayed at 40 is a different frame.

Tests in record_terminal_stream_test.py.
"""

from __future__ import annotations

import argparse
import errno
import fcntl
import os
import pty
import select
import signal
import struct
import sys
import termios
import tty
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from types import FrameType
from typing import BinaryIO, NoReturn

#: `struct winsize`: four unsigned shorts - rows, columns, and the window's size in pixels.
_WINSIZE = struct.Struct("HHHH")

#: Neither pty on this stack reports a pixel size, and neither end reads one.
_NO_PIXELS = 0

#: How long one turn waits before re-reading the outer terminal's size. A resize arrives as
#: SIGWINCH, which is delivered to the pty's foreground process group and not to a process the
#: terminal merely inherited its file descriptors from, so the size is polled instead: at most this
#: far behind the app's own idea of it.
_SIZE_CHECK_SECONDS = 0.2

_READ_CHUNK = 65536

#: What a child that could not be executed reports, as `sh` does.
_CANNOT_EXECUTE = 127


@dataclass(frozen=True)
class TerminalSize:
    """A grid's size in cells: what `TIOCGWINSZ` answers and `TIOCSWINSZ` sets."""

    columns: int
    rows: int

    def as_text(self) -> str:
        """The one-line form the size file keeps, `columns=<n> rows=<m>`."""
        return f"columns={self.columns} rows={self.rows}"

    @classmethod
    def parse(cls, text: str) -> TerminalSize:
        """[as_text] read back; a line naming no size raises, with the line in the message."""
        parts = dict(part.split("=", 1) for part in text.split() if "=" in part)
        try:
            return cls(columns=int(parts["columns"]), rows=int(parts["rows"]))
        except (KeyError, ValueError) as unreadable:
            raise ValueError(f"expected 'columns=<n> rows=<m>', got {text!r}") from unreadable


def read_size(fd: int) -> TerminalSize:
    """The size the pty [fd] belongs to, either end answering the pair's own size."""
    rows, columns, _, _ = _WINSIZE.unpack(fcntl.ioctl(fd, termios.TIOCGWINSZ, bytes(_WINSIZE.size)))
    return TerminalSize(columns=columns, rows=rows)


def apply_size(fd: int, size: TerminalSize) -> None:
    """Set [fd]'s pty to [size], either end setting it for the pair."""
    fcntl.ioctl(fd, termios.TIOCSWINSZ, _WINSIZE.pack(size.rows, size.columns, _NO_PIXELS, _NO_PIXELS))


def copy_size(source: int, target: int) -> TerminalSize:
    """Give [target]'s pty the size [source]'s has, and answer what that size is."""
    size = read_size(source)
    apply_size(target, size)
    return size


def follow_size(outer: int, inner: int, applied: TerminalSize) -> TerminalSize:
    """Re-read [outer]'s size and push it onto [inner] when it moved; answer what is applied now."""
    current = read_size(outer)
    if current != applied:
        apply_size(inner, current)
    return current


def drain(source: int, sink: int, capture: BinaryIO) -> int:
    """One read from [source] to [sink] and [capture]; 0 means [source] is at end of file."""
    data = _read_once(source)
    if not data:
        return 0
    os.write(sink, data)
    capture.write(data)
    capture.flush()
    return len(data)


def pump(source: int, sink: int, capture: BinaryIO) -> int:
    """[drain] until [source] ends; answer how many bytes went through."""
    total = 0
    while True:
        read = drain(source, sink, capture)
        if read == 0:
            return total
        total += read


def relay(source: int, sink: int) -> int:
    """One turn of keystrokes: whatever [source] holds now goes to [sink]; 0 is nothing or EOF."""
    data = _read_once(source)
    if not data:
        return 0
    os.write(sink, data)
    return len(data)


def _read_once(source: int) -> bytes:
    """One read of [source]; an empty answer for nothing waiting, and for the pty's own last word.

    Linux answers `EIO` on a pty master whose slave is gone - the child exited - and every terminal
    that reads a pty treats that as the end of the stream rather than as a failure, `drain`'s and
    `relay`'s own 0.
    """
    try:
        return os.read(source, _READ_CHUNK)
    except BlockingIOError:
        return b""
    except OSError as ended:
        if ended.errno == errno.EIO:
            return b""
        raise


def record(
    command: Sequence[str],
    output: Path,
    size_file: Path,
    stdin_fd: int = 0,
    stdout_fd: int = 1,
) -> int:
    """Run [command] on its own pty, tee its output to [stdout_fd] and [output]; answer its status.

    ```
    record(["opencode"], Path("stream.bin"), Path("size.txt"))
    ```
    """
    applied = read_size(stdin_fd)
    size_file.parent.mkdir(parents=True, exist_ok=True)
    size_file.write_text(applied.as_text() + "\n")
    saved = termios.tcgetattr(stdin_fd)
    master, slave = pty.openpty()
    apply_size(slave, applied)
    pid = os.fork()
    if pid == 0:
        _run_on_slave(slave, master, command)
    os.close(slave)
    previous = signal.signal(signal.SIGTERM, _stop_and_restore)
    try:
        tty.setraw(stdin_fd)
        with output.open("wb") as capture:
            _relay_until_the_child_exits(stdin_fd, master, stdout_fd, capture, applied)
    finally:
        signal.signal(signal.SIGTERM, previous)
        termios.tcsetattr(stdin_fd, termios.TCSAFLUSH, saved)
        os.close(master)
    return _exit_status(pid)


def _relay_until_the_child_exits(
    stdin_fd: int,
    child_fd: int,
    stdout_fd: int,
    capture: BinaryIO,
    applied: TerminalSize,
) -> None:
    """The select loop: size to follow, child's frames outward, keystrokes inward, until it ends."""
    watched = [stdin_fd, child_fd]
    while True:
        readable, _, _ = select.select(watched, [], [], _SIZE_CHECK_SECONDS)
        applied = follow_size(stdin_fd, child_fd, applied)
        if child_fd in readable and drain(child_fd, stdout_fd, capture) == 0:
            return
        if stdin_fd in readable and relay(stdin_fd, child_fd) == 0:
            watched.remove(stdin_fd)


def _run_on_slave(slave: int, master: int, command: Sequence[str]) -> NoReturn:
    """In the forked child: make [slave] the controlling terminal and become [command]."""
    try:
        os.close(master)
        os.setsid()
        fcntl.ioctl(slave, termios.TIOCSCTTY, 0)
        for fd in (0, 1, 2):
            os.dup2(slave, fd)
        if slave > 2:
            os.close(slave)
        os.execvp(command[0], list(command))
    finally:
        os._exit(_CANNOT_EXECUTE)


def _stop_and_restore(signum: int, frame: FrameType | None) -> NoReturn:
    """`timeout`'s TERM becomes an exception, so the `finally` that restores the terminal runs."""
    raise SystemExit(128 + signum)


def _exit_status(pid: int) -> int:
    _, status = os.waitpid(pid, 0)
    return os.waitstatus_to_exitcode(status)


def main(argv: Sequence[str]) -> int:
    """`output --size size_file -- command...`, recorded; answers the command's own exit status."""
    parser = argparse.ArgumentParser(description="Records a command's pty output to a file.")
    parser.add_argument("output", type=Path, help="where the byte stream is written")
    parser.add_argument("--size", dest="size_file", type=Path, required=True, help="where the grid size is written")
    parser.add_argument("command", nargs="+", help="the command to record, after --")
    arguments = parser.parse_args(list(argv))
    return record(arguments.command, arguments.output, arguments.size_file)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
