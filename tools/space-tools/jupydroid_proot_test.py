#!/usr/bin/env python3
"""`jupydroid_proot` pinned against a fake spawn service: the request header, stdio and
signal frames, the pty slave handed over SCM_RIGHTS, and the guest's exit status coming
back as the shim's own. The fake binds the same abstract socket name the app's service
would, so the shim under test runs unmodified as a subprocess."""

import array
import importlib.util
import itertools
import json
import os
import queue
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import unittest

from shipped_tools import SHIPPED_TOOLS_DIR

SHIM = os.path.join(SHIPPED_TOOLS_DIR, "jupydroid_proot.py")
SECONDS = 15


def load_shim():
    """The shim as a module - its id resolution is unit-testable without a spawn."""
    spec = importlib.util.spec_from_file_location("jupydroid_proot", SHIM)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


FRAME_STDIN = 1
FRAME_STDIN_EOF = 2
FRAME_STDOUT = 3
FRAME_STDERR = 4
FRAME_EXITED = 5
FRAME_SIGNAL = 6

_names = itertools.count()


def recv_exact(conn: socket.socket, count: int) -> bytes:
    """Exactly `count` bytes, or fewer on a dead connection."""
    parts: list[bytes] = []
    while count > 0:
        try:
            chunk = conn.recv(count)
        except OSError:
            break
        if not chunk:
            break
        parts.append(chunk)
        count -= len(chunk)
    return b"".join(parts)


class FakeProotService(threading.Thread):
    """One fake launch session on the app's abstract socket.

    After the request header the thread runs `script(conn, service)`: `service.frames`
    holds every client frame, `service.pty_slave` the ancillary fd if one arrived, and
    `send`/`expect` drive the reply. A script failure surfaces through `failure` - a
    daemon thread's own exception would die silently. `close()` releases the bind and
    wakes a blocked script, so a failed test cannot shadow the next test's socket
    (Linux lets a second socket bind the same abstract name).
    """

    def __init__(self, script, space_id: str) -> None:
        super().__init__(daemon=True)
        self.space_id = space_id
        self.bound = threading.Event()
        self.connected = threading.Event()
        self.closed = threading.Event()
        self.header: dict = {}
        self.frames: queue.Queue = queue.Queue()
        self.pty_slave: int | None = None
        self.failure: BaseException | None = None
        self._script = script
        self._conn: socket.socket | None = None
        self._server: socket.socket | None = None

    def send(self, conn: socket.socket, kind: int, payload: bytes = b"") -> None:
        conn.sendall(struct.pack(">BI", kind, len(payload)) + payload)

    def run(self) -> None:
        try:
            self._serve()
        except BaseException as failure:
            self.failure = failure

    def _serve(self) -> None:
        server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        server.bind("\0jupydroid-proot-" + self.space_id)
        server.listen(1)
        self._server = server
        self.bound.set()
        conn, _ = server.accept()
        self._conn = conn
        conn.settimeout(SECONDS)
        length = struct.unpack(">I", recv_exact(conn, 4))[0]
        self.header = json.loads(recv_exact(conn, length))
        if self.header["pty"]:
            _data, ancillary, _flags, _addr = conn.recvmsg(1, socket.CMSG_SPACE(4))
            self.pty_slave = array.array("i", ancillary[0][2])[0]
        threading.Thread(target=self._collect, args=(conn,), daemon=True).start()
        self.connected.set()
        self._script(conn, self)

    def _collect(self, conn: socket.socket) -> None:
        while not self.closed.is_set():
            head = recv_exact(conn, 5)
            if len(head) < 5:
                return
            kind, length = struct.unpack(">BI", head)
            self.frames.put((kind, recv_exact(conn, length)))

    def expect(self, kind: int) -> bytes:
        """The next client frame of `kind` (frames of other kinds are dropped first)."""
        while True:
            arrived, payload = self.frames.get(timeout=1)
            if arrived == kind:
                return payload
            if self.closed.is_set():
                raise RuntimeError("service closed while waiting for a frame")

    def close(self) -> None:
        self.closed.set()
        self.frames.put((-1, b""))  # wakes a script parked in expect()
        for sock in (self._conn, self._server):
            if sock is not None:
                sock.close()


class JupydroidProotShimTest(unittest.TestCase):
    """The shim runs as its installed self - a subprocess - so argv, stdio and signal
    delivery are the real ones the guest sees."""

    def service(self, script) -> FakeProotService:
        service = FakeProotService(script, space_id=f"unit-{next(_names)}")
        self.addCleanup(service.close)
        service.start()
        service.bound.wait(SECONDS)
        return service

    def env(self, space_id: str, extra: dict | None = None) -> dict:
        return {"JUPYDROID_SPACE_ID": space_id, "PATH": "/usr/bin:/bin", **(extra or {})}

    def run_shim(
        self, service: FakeProotService, *argv: str, feed: bytes | None = None, env_extra: dict | None = None
    ) -> subprocess.CompletedProcess:
        return subprocess.run(
            [sys.executable, SHIM, *argv],
            stdin=subprocess.DEVNULL if feed is None else None,
            input=feed,
            capture_output=True,
            env=self.env(service.space_id, env_extra),
            timeout=SECONDS,
        )

    def spawn(
        self, service: FakeProotService, *argv: str, stdin=None, env_extra: dict | None = None
    ) -> subprocess.Popen:
        proc = subprocess.Popen(
            [sys.executable, SHIM, *argv],
            stdin=stdin,
            env=self.env(service.space_id, env_extra),
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        self.addCleanup(proc.kill)
        self.addCleanup(proc.stdout.close)
        self.addCleanup(proc.stderr.close)
        return proc

    def test_relays_guest_stdout_and_exits_with_its_status(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            service.send(conn, FRAME_STDOUT, b"guest-out\n")
            service.send(conn, FRAME_EXITED, struct.pack(">I", 3))

        service = self.service(script)
        proc = self.run_shim(service, "--rootfs=/", "--cwd=/", "/bin/echo", "guest-out")

        self.assertEqual(3, proc.returncode)
        self.assertEqual(b"guest-out\n", proc.stdout)
        self.assertIsNone(service.failure)
        self.assertEqual(["--rootfs=/", "--cwd=/", "/bin/echo", "guest-out"], service.header["argv"])
        self.assertFalse(service.header["pty"])
        self.assertEqual(os.getcwd(), service.header["cwd"])

    def test_forwards_stdin_then_its_eof(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            self.assertIn(b"piped-in\n", service.expect(FRAME_STDIN))
            service.expect(FRAME_STDIN_EOF)
            service.send(conn, FRAME_EXITED, struct.pack(">I", 0))

        service = self.service(script)
        proc = self.run_shim(service, "--rootfs=/", "cat", feed=b"piped-in\n")

        self.assertEqual(0, proc.returncode)
        self.assertIsNone(service.failure)

    def test_a_refusal_arrives_as_stderr_and_its_exit_status(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            service.send(conn, FRAME_STDERR, b"jupydroid-proot: --rootfs points outside this Space\n")
            service.send(conn, FRAME_EXITED, struct.pack(">I", 125))

        service = self.service(script)
        proc = self.run_shim(service, "--rootfs=/etc", "/bin/echo", "x")

        self.assertEqual(125, proc.returncode)
        self.assertIn(b"points outside this Space", proc.stderr)

    def test_a_tty_stdin_asks_for_a_pty_and_hands_the_slave_over(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            self.assertIsNotNone(service.pty_slave)
            os.write(service.pty_slave, b"pty-side\n")
            service.send(conn, FRAME_EXITED, struct.pack(">I", 0))

        service = self.service(script)
        _master, slave = os.openpty()
        proc = self.spawn(service, "--rootfs=/", "/bin/cat", stdin=slave)
        out, _err = proc.communicate(timeout=SECONDS)
        os.close(_master)
        os.close(slave)

        self.assertEqual(0, proc.returncode)
        self.assertIsNone(service.failure)
        self.assertTrue(service.header["pty"])
        self.assertIn(b"pty-side", out)

    def test_a_terminal_signal_goes_to_the_guest_as_a_signal_frame(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            signo = struct.unpack(">I", service.expect(FRAME_SIGNAL))[0]
            service.send(conn, FRAME_EXITED, struct.pack(">I", 128 + signo))

        service = self.service(script)
        proc = self.spawn(service, "--rootfs=/", "/bin/cat", stdin=subprocess.DEVNULL)
        # The shim installs its handlers after connecting; firing earlier would kill it.
        service.connected.wait(SECONDS)
        proc.send_signal(2)  # SIGINT
        proc.wait(timeout=SECONDS)

        self.assertEqual(130, proc.returncode)
        self.assertIsNone(service.failure)

    def test_strips_the_spaces_loader_and_channel_variables_from_the_guest_env(self) -> None:
        def script(conn: socket.socket, service: FakeProotService) -> None:
            service.expect(FRAME_STDIN_EOF)
            service.send(conn, FRAME_EXITED, struct.pack(">I", 0))

        service = self.service(script)
        proc = self.run_shim(
            service,
            "/bin/echo",
            "x",
            env_extra={
                "LD_PRELOAD": "/usr/lib/shim.so",
                "LD_LIBRARY_PATH": "/lib",
                "JUPYDROID_NAMESERVERS": "1.1.1.1",
                "KEEP_ME": "yes",
            },
        )

        self.assertEqual(0, proc.returncode)
        env = service.header["env"]
        self.assertNotIn("LD_PRELOAD", env)
        self.assertNotIn("LD_LIBRARY_PATH", env)
        self.assertNotIn("JUPYDROID_NAMESERVERS", env)
        self.assertNotIn("JUPYDROID_SPACE_ID", env)
        self.assertEqual("yes", env["KEEP_ME"])

    def test_fails_loudly_without_a_space_id(self) -> None:
        proc = subprocess.run(
            [sys.executable, SHIM, "/bin/echo", "x"],
            capture_output=True,
            env={"PATH": "/usr/bin:/bin"},
            timeout=SECONDS,
        )

        self.assertNotEqual(0, proc.returncode)
        self.assertIn(b"JUPYDROID_SPACE_ID", proc.stderr)

    def test_reads_the_space_id_file_when_the_env_is_stripped(self) -> None:
        """proot-distro execs proot under its own clean login env, which drops
        `JUPYDROID_SPACE_ID` - the file `JupydroidProotShim` writes into the
        Space's rootfs is the channel that survives (`docker run` proves it on
        device in `DockerFrontDeviceTest`)."""
        shim = load_shim()
        tmp = tempfile.mkdtemp()
        id_file = os.path.join(tmp, "space-id")
        with open(id_file, "w") as fh:
            fh.write("space-9\n")
        shim.SPACE_ID_FILE = id_file
        try:
            self.assertEqual("space-9", shim.space_id_of({}))
            self.assertEqual(
                "space-env",
                shim.space_id_of({"JUPYDROID_SPACE_ID": "space-env"}),
            )
        finally:
            shim.SPACE_ID_FILE = os.path.join(tmp, "absent")
        self.assertIsNone(shim.space_id_of({}))


if __name__ == "__main__":
    unittest.main()
