"""Tests for the pty recorder, against real pty pairs and pipes - no terminal device is faked.

A fake would let the recorder agree with itself: the whole claim is that a byte stream read off a
pty master is the stream a terminal would have been sent, so every test here runs the real
`pty.openpty` / `ioctl` / `read` path the device does.
"""

from __future__ import annotations

import os
import pty
import tempfile
import unittest
from pathlib import Path

from record_terminal_stream import (
    TerminalSize,
    apply_size,
    copy_size,
    drain,
    follow_size,
    pump,
    read_size,
    record,
    relay,
)

WIDE = TerminalSize(columns=77, rows=24)
NARROW = TerminalSize(columns=40, rows=12)


def _pty() -> tuple[int, int]:
    """A master/slave pair, closed by the caller."""
    return pty.openpty()


def _read_available(fd: int) -> bytes:
    """What the master has buffered right now, without waiting for more."""
    os.set_blocking(fd, False)
    try:
        return os.read(fd, 65536)
    except BlockingIOError:
        return b""
    finally:
        os.set_blocking(fd, True)


class TerminalSizeTest(unittest.TestCase):
    def test_a_size_applied_to_a_pty_reads_back_on_both_ends(self) -> None:
        master, slave = _pty()
        try:
            apply_size(slave, WIDE)
            self.assertEqual(read_size(master), WIDE)
            self.assertEqual(read_size(slave), WIDE)
        finally:
            os.close(master)
            os.close(slave)

    def test_a_size_is_written_as_two_named_numbers(self) -> None:
        self.assertEqual(WIDE.as_text(), "columns=77 rows=24")

    def test_a_size_is_parsed_back_from_its_own_text(self) -> None:
        self.assertEqual(TerminalSize.parse(WIDE.as_text()), WIDE)

    def test_parsing_refuses_text_that_names_no_size(self) -> None:
        with self.assertRaises(ValueError) as caught:
            TerminalSize.parse("77x24")
        self.assertIn("77x24", str(caught.exception))


class CopySizeTest(unittest.TestCase):
    def test_copy_moves_the_source_size_onto_the_target(self) -> None:
        source_master, source_slave = _pty()
        target_master, target_slave = _pty()
        try:
            apply_size(source_slave, WIDE)
            apply_size(target_slave, NARROW)
            self.assertEqual(copy_size(source_slave, target_slave), WIDE)
            self.assertEqual(read_size(target_slave), WIDE)
        finally:
            for fd in (source_master, source_slave, target_master, target_slave):
                os.close(fd)


class FollowSizeTest(unittest.TestCase):
    def test_a_resize_on_the_outer_terminal_reaches_the_inner_one(self) -> None:
        outer_master, outer_slave = _pty()
        inner_master, inner_slave = _pty()
        try:
            apply_size(outer_slave, WIDE)
            apply_size(inner_slave, WIDE)
            apply_size(outer_slave, NARROW)
            self.assertEqual(follow_size(outer_slave, inner_master, WIDE), NARROW)
            self.assertEqual(read_size(inner_slave), NARROW)
        finally:
            for fd in (outer_master, outer_slave, inner_master, inner_slave):
                os.close(fd)

    def test_an_unchanged_outer_terminal_touches_nothing(self) -> None:
        outer_master, outer_slave = _pty()
        inner_master, inner_slave = _pty()
        try:
            apply_size(outer_slave, WIDE)
            apply_size(inner_slave, NARROW)
            self.assertEqual(follow_size(outer_slave, inner_master, WIDE), WIDE)
            self.assertEqual(read_size(inner_slave), NARROW)
        finally:
            for fd in (outer_master, outer_slave, inner_master, inner_slave):
                os.close(fd)


class DrainTest(unittest.TestCase):
    def test_every_byte_reaches_both_the_terminal_and_the_capture(self) -> None:
        source_read, source_write = os.pipe()
        sink_read, sink_write = os.pipe()
        capture = tempfile.TemporaryFile()  # type: ignore[var-annotated]
        try:
            os.write(source_write, b"hello")
            os.close(source_write)
            read = drain(source_read, sink_write, capture)
            os.close(sink_write)
            self.assertEqual(read, 5)
            self.assertEqual(os.read(sink_read, 5), b"hello")
            capture.seek(0)
            self.assertEqual(capture.read(), b"hello")
        finally:
            for fd in (source_read, sink_read):
                os.close(fd)
            capture.close()

    def test_an_empty_read_is_end_of_file(self) -> None:
        source_read, source_write = os.pipe()
        sink_read, sink_write = os.pipe()
        capture = tempfile.TemporaryFile()  # type: ignore[var-annotated]
        try:
            os.close(source_write)
            self.assertEqual(drain(source_read, sink_write, capture), 0)
        finally:
            for fd in (source_read, sink_read, sink_write):
                os.close(fd)
            capture.close()

    def test_pump_copies_until_the_source_ends(self) -> None:
        source_read, source_write = os.pipe()
        sink_read, sink_write = os.pipe()
        capture = tempfile.TemporaryFile()  # type: ignore[var-annotated]
        try:
            os.write(source_write, b"one")
            os.write(source_write, b"two")
            os.close(source_write)
            self.assertEqual(pump(source_read, sink_write, capture), 6)
            os.close(sink_write)
            self.assertEqual(os.read(sink_read, 6), b"onetwo")
            capture.seek(0)
            self.assertEqual(capture.read(), b"onetwo")
        finally:
            for fd in (source_read, sink_read):
                os.close(fd)
            capture.close()


class RelayTest(unittest.TestCase):
    def test_a_turn_moves_what_the_input_holds_onto_the_child(self) -> None:
        source_read, source_write = os.pipe()
        sink_read, sink_write = os.pipe()
        try:
            os.write(source_write, b"x")
            self.assertEqual(relay(source_read, sink_write), 1)
            self.assertEqual(os.read(sink_read, 1), b"x")
        finally:
            for fd in (source_read, source_write, sink_read, sink_write):
                os.close(fd)

    def test_a_turn_with_nothing_waiting_returns_zero(self) -> None:
        source_read, source_write = os.pipe()
        sink_read, sink_write = os.pipe()
        try:
            os.set_blocking(source_read, False)
            self.assertEqual(relay(source_read, sink_write), 0)
        finally:
            for fd in (source_read, source_write, sink_read, sink_write):
                os.close(fd)


class RecordTest(unittest.TestCase):
    """`record` against a real outer pty: the child draws into its own pty, the outer one is the app."""

    def test_what_the_child_drew_is_captured_and_shown_where_a_terminal_stands(self) -> None:
        outer_master, outer_slave = _pty()
        apply_size(outer_slave, WIDE)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "stream.bin"
            size_file = Path(directory) / "size.txt"
            status = record(
                ["/bin/sh", "-c", "printf hi"],
                output,
                size_file,
                stdin_fd=outer_slave,
                stdout_fd=outer_slave,
            )
            self.assertEqual(status, 0)
            self.assertEqual(output.read_bytes(), b"hi")
            self.assertEqual(size_file.read_text().strip(), WIDE.as_text())
            self.assertEqual(_read_available(outer_master), b"hi")
        os.close(outer_master)
        os.close(outer_slave)

    def test_the_outer_terminal_is_left_exactly_as_it_was_found(self) -> None:
        outer_master, outer_slave = _pty()
        before = _attributes(outer_slave)
        with tempfile.TemporaryDirectory() as directory:
            record(
                ["/bin/sh", "-c", "printf ok"],
                Path(directory) / "stream.bin",
                Path(directory) / "size.txt",
                stdin_fd=outer_slave,
                stdout_fd=outer_slave,
            )
        self.assertEqual(_attributes(outer_slave), before)
        os.close(outer_master)
        os.close(outer_slave)

    def test_a_failing_child_hands_back_its_own_exit_code(self) -> None:
        outer_master, outer_slave = _pty()
        with tempfile.TemporaryDirectory() as directory:
            status = record(
                ["/bin/sh", "-c", "exit 3"],
                Path(directory) / "stream.bin",
                Path(directory) / "size.txt",
                stdin_fd=outer_slave,
                stdout_fd=outer_slave,
            )
        self.assertEqual(status, 3)
        os.close(outer_master)
        os.close(outer_slave)

    def test_the_child_reads_what_the_outer_terminal_typed(self) -> None:
        outer_master, outer_slave = _pty()
        with tempfile.TemporaryDirectory() as directory:
            status = _record_while_typing(outer_master, outer_slave, directory)
            self.assertEqual(status, 0)
            captured = (Path(directory) / "stream.bin").read_bytes()
        self.assertIn(b"got:typed", captured)
        os.close(outer_master)
        os.close(outer_slave)


def _record_while_typing(outer_master: int, outer_slave: int, directory: str) -> int:
    """`record` a child that answers one line, written into the outer terminal while it waits."""
    import time

    # A forked typist rather than a thread: `fork()` in a multi-threaded process is the deadlock
    # CPython 3.12 warns about, and `record` forks the child it records.
    typist = os.fork()
    if typist == 0:
        try:
            time.sleep(0.4)
            os.write(outer_master, b"typed\n")
        finally:
            os._exit(0)
    try:
        return record(
            ["/bin/sh", "-c", 'printf "got:"; head -n 1'],
            Path(directory) / "stream.bin",
            Path(directory) / "size.txt",
            stdin_fd=outer_slave,
            stdout_fd=outer_slave,
        )
    finally:
        os.waitpid(typist, 0)


def _attributes(fd: int) -> list[int | list[bytes]]:
    import termios

    return termios.tcgetattr(fd)


if __name__ == "__main__":
    unittest.main()
