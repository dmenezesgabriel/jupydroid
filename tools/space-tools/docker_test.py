#!/usr/bin/env python3
"""`docker.py` pinned against a fake proot_distro: the docker verb -> pd invocation
translation is the front's whole contract, and dispatch is proven by a fake pd
package on PYTHONPATH recording which `command_*` handler ran and with what argv -
the same subprocess-against-a-fake shape `jupydroid_proot_test.py` uses for the
shim. The fake never execs: `run`/`install` can be told to exit non-zero through
FAKE_<VERB>_EXIT so sequencing (abort vs `--rm` cleanup) is testable."""

import importlib.util
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout

from shipped_tools import SHIPPED_TOOLS_DIR

DOCKER = os.path.join(SHIPPED_TOOLS_DIR, "docker.py")
# `docker.py` imports its engine binding by name and the binding ships beside it, so the shipped
# directory is importable here for the in-process load. A subprocess gets it as the script's own dir.
if SHIPPED_TOOLS_DIR not in sys.path:
    sys.path.insert(0, SHIPPED_TOOLS_DIR)
SELF = os.path.abspath(__file__)
SECONDS = 60

FAKE_PARSER_SRC = """\
import types


# Real pd's shape: value flags consume their argument, `--` is consumed and the
# tokens after it count as positionals, and `run`/`login` declare only their
# container-name positional - so a post-`--` command lands in `unknown` until the
# front's re-parse of the pre-`--` portion drops it, exactly like pd's `main()`.
class _Parser:

    _POSITIONALS = {"install": 1, "remove": 1, "push": 1, "copy": 2, "search": 1}
    _FREE_POSITIONALS = {"login", "run"}
    _VALUE_FLAGS = {
        "-u", "--user", "-b", "--bind", "--emulator", "--kernel", "--hostname",
        "-w", "--work-dir", "-e", "--env", "-a", "--architecture",
        "-n", "--name", "--override-alias", "-s", "--signal", "-t", "--tag",
        "-f", "--file", "-o", "--output", "--build-arg", "--target",
        "-l", "--limit",
    }

    def parse_known_args(self, argv):
        command, rest = argv[0], argv[1:]
        pos, take = [], False
        for tok in rest:
            if tok == "--":
                take = False
            elif take:
                take = False
            elif tok in self._VALUE_FLAGS:
                take = True
            elif not tok.startswith("-"):
                pos.append(tok)
        if command in self._FREE_POSITIONALS and pos:
            pos = pos[1:]
        elif command in self._POSITIONALS:
            pos = pos[self._POSITIONALS[command]:]
        return types.SimpleNamespace(
            command=argv[0], _argv=list(argv), quiet=False, help=False,
        ), pos


def build_parser():
    return _Parser()


ALIAS_TO_CANONICAL = {}

_REQUIRED = {
    "install": [("image_ref", "image required")],
    "remove": [("target", "target required")],
    "login": [("container_name", "container required")],
    "run": [("container_name", "container required")],
    "push": [("image_ref", "ref required")],
    "search": [("query", "query required")],
    "copy": [("source", "source required"), ("destination", "destination required")],
}


def required_args_for(canonical, args):
    pairs = _REQUIRED.get(canonical, [])
    pos = [t for t in args._argv[1:] if t != "--" and not t.startswith("-")]
    for i, (name, _msg) in enumerate(pairs):
        setattr(args, name, pos[i] if i < len(pos) else None)
    return pairs
"""

FAKE_CLI_SRC = """\
import json
import os
import sys


def _record(name, args):
    with open(os.environ["FAKE_RECORD"], "a") as fh:
        fh.write(json.dumps({
            "handler": name,
            "argv": args._argv,
            "pd_proot_bin": os.environ.get("PD_PROOT_BIN", ""),
        }) + "\\n")


def _mk(name):
    def handler(args):
        _record(name, args)
        code = int(os.environ.get(
            "FAKE_" + name.upper().replace("-", "_") + "_EXIT", "0"))
        if code:
            sys.exit(code)
    return handler


_COMMAND_HANDLERS = {
    name: _mk(name)
    for name in ("install", "remove", "rename", "reset", "login", "list",
                 "backup", "restore", "clear-cache", "copy", "sync", "run",
                 "build", "push", "ps", "kill", "search", "help")
}


def ensure_proot_installed():
    if not os.environ.get("PD_PROOT_BIN"):
        print("proot utility does not exist on your system.", file=sys.stderr)
        sys.exit(1)


def _ensure_proot_available(canonical):
    if canonical in ("build", "push", "kill", "ps", "search"):
        return
    ensure_proot_installed()


def _sigquit_to_keyboard_interrupt(_signum, _frame):
    raise KeyboardInterrupt()


def _split_separator(canonical, raw_args, args):
    if canonical == "login":
        args.login_cmd = raw_args[raw_args.index("--") + 1:] if "--" in raw_args else []
    elif canonical == "run":
        args.run_args = raw_args[raw_args.index("--") + 1:] if "--" in raw_args else []
"""

FAKE_MESSAGE_SRC = """\
import sys


def msg(*args):
    print(*args)


def crit_error(*args):
    print(*args, file=sys.stderr)


def set_quiet(_quiet):
    pass
"""

FAKE_PATHS_SRC = """\
import os


def container_is_installed(name):
    return name in os.environ.get("FAKE_INSTALLED", "").split(",")
"""

FAKE_HELP_SRC = """\
HELP_COMMANDS = {}


def command_help():
    print("fake pd help")
"""

FAKE_DOCKER_SRC = """\
def derive_alias(image_ref):
    return image_ref.split("/")[-1].split("@")[0].split(":")[0]
"""

FAKE_PIP_MAIN_SRC = """\
import json
import os
import subprocess
import sys

with open(os.environ["FAKE_RECORD"], "a") as fh:
    fh.write(json.dumps({"pip": sys.argv[1:]}) + "\\n")
if os.environ.get("FAKE_PIP_FAILS") == "1":
    sys.exit(1)
parent = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
subprocess.run(
    [sys.executable, os.environ["DOCKER_TEST_FILE"], "--write-fake-pd", parent],
    check=True,
)
sys.exit(0)
"""


def write_fake_pd(root: str) -> None:
    """A proot_distro package that records each command_* call instead of running it."""
    pkg = os.path.join(root, "proot_distro")
    os.makedirs(os.path.join(pkg, "commands"))
    os.makedirs(os.path.join(pkg, "helpers"))
    for path, src in {
        "__init__.py": "",
        "parser.py": FAKE_PARSER_SRC,
        "cli.py": FAKE_CLI_SRC,
        "message.py": FAKE_MESSAGE_SRC,
        "paths.py": FAKE_PATHS_SRC,
        "commands/__init__.py": "",
        "commands/help.py": FAKE_HELP_SRC,
        "helpers/__init__.py": "",
        "helpers/docker.py": FAKE_DOCKER_SRC,
    }.items():
        with open(os.path.join(pkg, path), "w") as fh:
            fh.write(src)


def write_fake_pip(root: str) -> None:
    """A `python3 -m pip` that produces the fake package - the front's retry, end to end."""
    pkg = os.path.join(root, "pip")
    os.makedirs(pkg)
    with open(os.path.join(pkg, "__init__.py"), "w") as fh:
        fh.write("")
    with open(os.path.join(pkg, "__main__.py"), "w") as fh:
        fh.write(FAKE_PIP_MAIN_SRC)


def load_docker():
    """`docker.py` as a module - its pd imports are function-local, so this works pd-free."""
    spec = importlib.util.spec_from_file_location("docker_front", DOCKER)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def run_docker(args, installed=(), extra_env=None):
    """`docker <args>` under a fake proot_distro, recording every dispatched handler."""
    tmp = tempfile.TemporaryDirectory()
    write_fake_pd(tmp.name)
    record = os.path.join(tmp.name, "record.jsonl")
    env = dict(os.environ)
    env["PYTHONPATH"] = tmp.name + os.pathsep + env.get("PYTHONPATH", "")
    env["FAKE_RECORD"] = record
    env["FAKE_INSTALLED"] = ",".join(installed)
    env["DOCKER_TEST_FILE"] = SELF
    env.update(extra_env or {})
    proc = subprocess.run(
        [sys.executable, DOCKER, *args],
        capture_output=True,
        text=True,
        env=env,
        timeout=SECONDS,
    )
    records = []
    if os.path.exists(record):
        with open(record) as fh:
            records = [json.loads(line) for line in fh if line.strip()]
    return proc, records


class Translate(unittest.TestCase):
    """The docker-verb -> pd-invocation map, proven without any proot_distro import."""

    def setUp(self):
        self.docker = load_docker()
        self.installed = lambda _name: True
        self.missing = lambda _name: False
        self.alias = lambda ref: ref.split("/")[-1].split("@")[0].split(":")[0]

    def steps(self, args, installed=None):
        return self.docker.translate(
            args,
            installed if installed is not None else self.installed,
            self.alias,
        )

    def test_pull_maps_to_install(self):
        self.assertEqual(
            self.steps(["pull", "alpine"], installed=self.missing),
            [self.docker.Step(["install", "alpine"], False)],
        )

    def test_pull_of_an_installed_image_resets_instead_of_failing(self):
        self.assertEqual(
            self.steps(["pull", "alpine"]),
            [self.docker.Step(["reset", "alpine"], False)],
        )

    def test_pull_quiet_reaches_the_reset(self):
        self.assertEqual(
            self.steps(["pull", "-q", "alpine"]),
            [self.docker.Step(["reset", "-q", "alpine"], False)],
        )

    def test_pull_passes_quiet_and_platform(self):
        self.assertEqual(
            self.steps(["pull", "--quiet", "--platform", "linux/arm64", "alpine:3.20"], installed=self.missing),
            [self.docker.Step(["install", "-q", "-a", "linux/arm64", "alpine:3.20"], False)],
        )

    def test_pull_all_tags_is_declined(self):
        with self.assertRaises(self.docker.Declined) as refusal:
            self.steps(["pull", "--all-tags", "alpine"])
        self.assertIn("--all-tags", str(refusal.exception))

    def test_run_of_an_installed_container_runs_only(self):
        self.assertEqual(
            self.steps(["run", "alpine", "sh", "-c", "echo hi"]),
            [self.docker.Step(["run", "alpine", "--", "sh", "-c", "echo hi"], False)],
        )

    def test_run_of_a_missing_image_installs_then_runs(self):
        self.assertEqual(
            self.steps(["run", "alpine", "echo", "hi"], installed=self.missing),
            [
                self.docker.Step(["install", "alpine"], False),
                self.docker.Step(["run", "alpine", "--", "echo", "hi"], False),
            ],
        )

    def test_run_of_a_registry_ref_derives_the_container_name(self):
        self.assertEqual(
            self.steps(["run", "ghcr.io/acme/tool:1.2"], installed=self.missing),
            [
                self.docker.Step(["install", "ghcr.io/acme/tool:1.2"], False),
                self.docker.Step(["run", "tool", "--"], False),
            ],
        )

    def test_run_name_installs_under_it(self):
        self.assertEqual(
            self.steps(["run", "--name", "box", "alpine"], installed=self.missing),
            [
                self.docker.Step(["install", "alpine", "--name", "box"], False),
                self.docker.Step(["run", "box", "--"], False),
            ],
        )

    def test_run_name_of_an_installed_container_skips_install(self):
        self.assertEqual(
            self.steps(["run", "--name", "box", "alpine"]),
            [self.docker.Step(["run", "box", "--"], False)],
        )

    def test_run_rm_removes_after_as_a_cleanup_step(self):
        self.assertEqual(
            self.steps(["run", "--rm", "alpine"]),
            [
                self.docker.Step(["run", "alpine", "--"], False),
                self.docker.Step(["remove", "alpine"], True),
            ],
        )

    def test_run_it_expands_and_is_dropped(self):
        self.assertEqual(
            self.steps(["run", "-it", "alpine", "sh"]),
            [self.docker.Step(["run", "alpine", "--", "sh"], False)],
        )

    def test_run_env_user_workdir_volume_and_hostname_pass(self):
        self.assertEqual(
            self.steps(
                [
                    "run",
                    "-e",
                    "A=1",
                    "--env",
                    "B=2",
                    "-u",
                    "nobody",
                    "-w",
                    "/app",
                    "-v",
                    "/home/jupydroid/x:/data",
                    "--hostname",
                    "box",
                    "alpine",
                ]
            ),
            [
                self.docker.Step(
                    [
                        "run",
                        "alpine",
                        "-e",
                        "A=1",
                        "-e",
                        "B=2",
                        "-u",
                        "nobody",
                        "-w",
                        "/app",
                        "-b",
                        "/home/jupydroid/x:/data",
                        "--hostname",
                        "box",
                        "--",
                    ],
                    False,
                )
            ],
        )

    def test_run_ports_are_consumed_with_one_note(self):
        err = io.StringIO()
        with redirect_stderr(err):
            steps = self.steps(["run", "-p", "8080:80", "-p", "443:443", "alpine"])
        self.assertEqual(
            steps,
            [self.docker.Step(["run", "alpine", "--"], False)],
        )
        self.assertEqual(err.getvalue().count("host networking"), 1)

    def test_run_network_accepts_only_host(self):
        self.steps(["run", "--network", "host", "alpine"])
        with self.assertRaises(self.docker.Declined) as refusal:
            self.steps(["run", "--network", "bridge", "alpine"])
        self.assertIn("--network", str(refusal.exception))

    def test_run_detach_is_declined(self):
        for flag in ("-d", "--detach"):
            with self.assertRaises(self.docker.Declined):
                self.steps(["run", flag, "alpine"])

    def test_run_entrypoint_and_privileged_are_declined_by_name(self):
        for flag in ("--entrypoint", "--privileged", "--read-only", "--restart"):
            with self.assertRaises(self.docker.Declined) as refusal:
                self.steps(["run", flag, "x", "alpine"])
            self.assertIn(flag, str(refusal.exception))

    def test_run_pull_never_refuses_a_missing_image(self):
        with self.assertRaises(self.docker.Declined) as refusal:
            self.steps(["run", "--pull=never", "alpine"], installed=self.missing)
        self.assertIn("--pull=never", str(refusal.exception))

    def test_run_pull_always_refuses_an_installed_container(self):
        with self.assertRaises(self.docker.Declined) as refusal:
            self.steps(["run", "--pull", "always", "alpine"])
        self.assertIn("--pull", str(refusal.exception))

    def test_run_platform_reaches_the_install(self):
        self.assertEqual(
            self.steps(["run", "--platform", "linux/arm64", "alpine"], installed=self.missing),
            [
                self.docker.Step(["install", "alpine", "-a", "linux/arm64"], False),
                self.docker.Step(["run", "alpine", "--"], False),
            ],
        )

    def test_run_needs_an_image(self):
        with self.assertRaises(self.docker.Declined):
            self.steps(["run", "-it"])

    def test_build_passes_through(self):
        self.assertEqual(
            self.steps(["build", "-t", "pybox", "-f", "Dockerfile.x", "--no-cache", "."]),
            [
                self.docker.Step(
                    ["build", "-t", "pybox", "-f", "Dockerfile.x", "--no-cache", "."],
                    False,
                )
            ],
        )

    def test_build_declines_what_only_buildkit_does(self):
        for flag in ("--pull", "--network", "--secret", "--ssh", "--label"):
            with self.assertRaises(self.docker.Declined):
                self.steps(["build", flag, "x", "."])

    def test_push_maps_straight(self):
        self.assertEqual(
            self.steps(["push", "me/img:1"]),
            [self.docker.Step(["push", "me/img:1"], False)],
        )

    def test_images_and_ps(self):
        self.assertEqual(
            self.steps(["images", "-q"]),
            [self.docker.Step(["list", "--image", "-q"], False)],
        )
        self.assertEqual(self.steps(["ps"]), [self.docker.Step(["ps"], False)])
        self.assertEqual(
            self.steps(["ps", "-a"]),
            [self.docker.Step(["list"], False)],
        )

    def test_rm_and_rmi_loop_each_target(self):
        self.assertEqual(
            self.steps(["rm", "a", "b"]),
            [
                self.docker.Step(["remove", "a"], False),
                self.docker.Step(["remove", "b"], False),
            ],
        )
        self.assertEqual(
            self.steps(["rmi", "x:1"]),
            [self.docker.Step(["remove", "--image", "x:1"], False)],
        )

    def test_cp_is_recursive(self):
        self.assertEqual(
            self.steps(["cp", "alpine:/etc/os-release", "out.txt"]),
            [self.docker.Step(["copy", "-r", "alpine:/etc/os-release", "out.txt"], False)],
        )

    def test_exec_becomes_login(self):
        self.assertEqual(
            self.steps(["exec", "-it", "alpine", "ls", "-la"]),
            [self.docker.Step(["login", "alpine", "--", "ls", "-la"], False)],
        )

    def test_exec_needs_a_command(self):
        with self.assertRaises(self.docker.Declined) as refusal:
            self.steps(["exec", "alpine"])
        self.assertIn("alpine", str(refusal.exception))

    def test_kill_and_stop(self):
        self.assertEqual(
            self.steps(["kill", "-s", "9", "alpine"]),
            [self.docker.Step(["kill", "-s", "9", "alpine"], False)],
        )
        self.assertEqual(
            self.steps(["stop", "alpine"]),
            [self.docker.Step(["kill", "alpine"], False)],
        )

    def test_search_passes_limit(self):
        self.assertEqual(
            self.steps(["search", "alpine", "--limit", "5"]),
            [self.docker.Step(["search", "alpine", "-l", "5"], False)],
        )

    def test_login_prints_the_env_mechanism_and_runs_nothing(self):
        out = io.StringIO()
        with redirect_stdout(out):
            steps = self.steps(["login"])
        self.assertEqual(steps, [])
        self.assertIn("PD_DOCKER_AUTH", out.getvalue())

    def test_version_and_help_run_nothing(self):
        for args in (["version"], ["--version"], ["help"], [], ["--help"]):
            out = io.StringIO()
            with redirect_stdout(out):
                steps = self.steps(args)
            self.assertEqual(steps, [])
            self.assertTrue(out.getvalue())

    def test_unknown_verb_and_global_flag_are_declined(self):
        with self.assertRaises(self.docker.Declined):
            self.steps(["compose", "up"])
        with self.assertRaises(self.docker.Declined):
            self.steps(["-H", "tcp://x", "ps"])

    def test_help_inside_a_verb_shows_the_fronts_page(self):
        out = io.StringIO()
        with redirect_stdout(out):
            steps = self.steps(["run", "--help"])
        self.assertEqual(steps, [])
        self.assertIn("proot-distro", out.getvalue())


class DispatchOnFakePd(unittest.TestCase):
    """The subprocess end: translated argv reaches the right `command_*` handler."""

    def test_pull_reaches_install_with_the_shim_named(self):
        proc, records = run_docker(["pull", "alpine"])
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(len(records), 1)
        self.assertEqual(records[0]["handler"], "install")
        self.assertEqual(records[0]["argv"], ["install", "alpine"])
        self.assertEqual(records[0]["pd_proot_bin"], "/usr/local/bin/jupydroid-proot")

    def test_run_installed_dispatches_only_run(self):
        proc, records = run_docker(["run", "alpine", "echo", "hi"], installed=["alpine"])
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(
            [r["argv"] for r in records],
            [["run", "alpine", "--", "echo", "hi"]],
        )

    def test_run_missing_dispatches_install_then_run(self):
        proc, records = run_docker(["run", "alpine"], installed=[])
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(
            [r["argv"] for r in records],
            [["install", "alpine"], ["run", "alpine", "--"]],
        )

    def test_rm_cleanup_runs_even_after_a_failed_run(self):
        proc, records = run_docker(
            ["run", "--rm", "alpine"],
            installed=["alpine"],
            extra_env={"FAKE_RUN_EXIT": "3"},
        )
        self.assertEqual(proc.returncode, 3)
        self.assertEqual(
            [r["handler"] for r in records],
            ["run", "remove"],
        )

    def test_a_failed_install_aborts_the_run(self):
        proc, records = run_docker(
            ["run", "alpine"],
            installed=[],
            extra_env={"FAKE_INSTALL_EXIT": "2"},
        )
        self.assertEqual(proc.returncode, 2)
        self.assertEqual([r["handler"] for r in records], ["install"])

    def test_a_declined_flag_never_dispatches(self):
        proc, records = run_docker(["run", "--privileged", "alpine"])
        self.assertEqual(proc.returncode, 1)
        self.assertEqual(records, [])
        self.assertIn("--privileged", proc.stderr)

    def test_missing_pd_retries_with_pip_then_dispatches(self):
        tmp = tempfile.TemporaryDirectory()
        write_fake_pip(tmp.name)
        record = os.path.join(tmp.name, "record.jsonl")
        env = dict(os.environ)
        env["PYTHONPATH"] = tmp.name
        env["FAKE_RECORD"] = record
        env["FAKE_INSTALLED"] = ""
        env["DOCKER_TEST_FILE"] = SELF
        proc = subprocess.run(
            [sys.executable, DOCKER, "pull", "alpine"],
            capture_output=True,
            text=True,
            env=env,
            timeout=SECONDS,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        with open(record) as fh:
            records = [json.loads(line) for line in fh if line.strip()]
        self.assertEqual(
            records[0]["pip"],
            ["install", "--no-input", "proot-distro==5.10.3"],
        )
        self.assertEqual(records[1]["handler"], "install")

    def test_missing_pd_and_a_failed_pip_report_the_gap(self):
        tmp = tempfile.TemporaryDirectory()
        write_fake_pip(tmp.name)
        env = dict(os.environ)
        env["PYTHONPATH"] = tmp.name
        env["FAKE_RECORD"] = os.path.join(tmp.name, "record.jsonl")
        env["DOCKER_TEST_FILE"] = SELF
        env["FAKE_PIP_FAILS"] = "1"
        proc = subprocess.run(
            [sys.executable, DOCKER, "pull", "alpine"],
            capture_output=True,
            text=True,
            env=env,
            timeout=SECONDS,
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("proot-distro", proc.stderr)


if __name__ == "__main__":
    if sys.argv[1:2] == ["--write-fake-pd"]:
        write_fake_pd(sys.argv[2])
        sys.exit(0)
    unittest.main()
