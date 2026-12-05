#!/usr/bin/env python3
"""docker - the Space's Docker-CLI front over proot-distro.

Docker's verbs land on proot-distro's `command_*` functions: `docker pull` is
`pd install`, `docker run` is `pd install` (when the image is missing) then
`pd run`, `docker exec` is `pd login`. Dispatch reuses pd's own parser and
handlers minus `cli.main()`'s nested-proot refusal - under PD_PROOT_BIN every
proot a command spawns is `/usr/local/bin/jupydroid-proot`, the shim that hands
the launch to the app's `SocketProotLauncherService` as a sibling process, so
the refusal would only refuse the supported path (ADR-0183). No patching:
`main` is skipped, the handlers run.

Differences that are the stack's, not oversights: a Space shares the device's
network, so `-p` is accepted and ignored and `--network` is `host` only
(ADR-0181); there is no daemon to detach against; and `exec` enters a container
as a new login session rather than joining a running one's namespaces. The
engine is reachable raw as `pd`/`proot-distro` - anything declined here goes
through it with the same shim.
"""

import sys
from collections.abc import Callable
from typing import NamedTuple

import docker_pd

HOST_NET_NOTE = (
    "docker: host networking - publish/expose flags are accepted and ignored; "
    "a container that binds 127.0.0.1 is on this device's loopback"
)

HELP = """docker - Docker-CLI verbs over proot-distro inside this Space

Usage: docker COMMAND [ARGS]

  build      image from a Dockerfile          (pd build)
  pull       pull an image                    (pd install)
  push       push an image                    (pd push)
  images     list cached images               (pd list --image)
  run        install-if-missing, then run     (pd install + pd run)
  ps         live sessions; -a lists roots    (pd ps / pd list)
  exec       a new session in a container     (pd login -- CMD)
  kill       signal a container's session     (pd kill)
  stop       SIGTERM a container's session    (pd kill)
  rm         remove containers                (pd remove)
  rmi        remove cached images             (pd remove --image)
  cp         copy host<->container            (pd copy -r)
  search     search Docker Hub                (pd search)
  login      registry auth via PD_DOCKER_AUTH
  version    what this front is
  help       this page

A container is an installed rootfs, not a disposable instance: `docker run X`
reuses X's rootfs - `docker rm X` first for a fresh one. `docker exec` opens a
new session rather than joining an existing one. Host networking: `-p` is
accepted and ignored, `--network` is `host` only. No daemon: `-d` cannot work.

The engine is proot-distro (pip, 5.10.3): `pd help` lists its verbs raw, and
its proot is the same app-launched shim. Registry auth: export
PD_DOCKER_AUTH='user:pass' - there is no credential store.
"""

LOGIN_NOTE = (
    "docker: there is no credential store - export PD_DOCKER_AUTH='user:pass' "
    "for private registries; `docker pull`/`push` pick it up."
)

VERSION = "docker front over proot-distro 5.10.3 - no daemon, host networking"


class Declined(Exception):
    """A docker verb or flag this stack cannot honour - the message is the answer."""


class Step(NamedTuple):
    """One pd invocation a docker verb expands to; cleanup steps run even after failure."""

    argv: list[str]
    cleanup: bool = False


IsInstalled = Callable[[str], bool]
RefAlias = Callable[[str], str]
FlagSpec = dict[str, tuple[str, str]]

# One flag-spec row is (action, payload); walk_flags is the only interpreter:
#   drop    - consume the flag, emit nothing
#   pass    - emit payload as a pd flag
#   passv   - consume a value, emit payload + the value
#   take    - mark captures[payload]
#   takev   - consume a value into captures[payload]
#   note    - print the HOST_NET_NOTE once, emit nothing
#   notev   - consume a value, then as note
#   decline - refuse, payload (or the flag name) named in the message
VALUE_ACTIONS = {"passv", "takev", "notev"}

NET_FLAGS: FlagSpec = {
    "-p": ("notev", "ports"),
    "--publish": ("notev", "ports"),
    "-P": ("note", "ports"),
    "--publish-all": ("note", "ports"),
    "--expose": ("notev", "ports"),
}

RUN_FLAGS: FlagSpec = {
    **NET_FLAGS,
    "-i": ("drop", ""),
    "--interactive": ("drop", ""),
    "-t": ("drop", ""),
    "--tty": ("drop", ""),
    "-q": ("take", "quiet"),
    "--quiet": ("take", "quiet"),
    "-d": ("decline", "-d/--detach"),
    "--detach": ("decline", "-d/--detach"),
    "--rm": ("take", "rm"),
    "--name": ("takev", "name"),
    "--pull": ("takev", "pull"),
    "--platform": ("takev", "platform"),
    "--network": ("takev", "network"),
    "--net": ("takev", "network"),
    "-e": ("passv", "-e"),
    "--env": ("passv", "-e"),
    "-u": ("passv", "-u"),
    "--user": ("passv", "-u"),
    "-w": ("passv", "-w"),
    "--workdir": ("passv", "-w"),
    "-v": ("passv", "-b"),
    "--volume": ("passv", "-b"),
    "--hostname": ("passv", "--hostname"),
    "--sig-proxy": ("drop", ""),
    "--no-healthcheck": ("drop", ""),
    "--entrypoint": ("decline", "--entrypoint"),
    "--env-file": ("decline", "--env-file"),
    "--privileged": ("decline", "--privileged"),
    "--read-only": ("decline", "--read-only"),
    "--restart": ("decline", "--restart"),
    "--init": ("decline", "--init"),
    "--mount": ("decline", "--mount"),
    "--tmpfs": ("decline", "--tmpfs"),
    "--add-host": ("decline", "--add-host"),
    "--dns": ("decline", "--dns"),
    "--dns-search": ("decline", "--dns-search"),
    "--dns-opt": ("decline", "--dns-opt"),
    "--device": ("decline", "--device"),
    "--group-add": ("decline", "--group-add"),
    "--ipc": ("decline", "--ipc"),
    "--pid": ("decline", "--pid"),
    "--userns": ("decline", "--userns"),
    "--uts": ("decline", "--uts"),
    "-m": ("decline", "-m/--memory"),
    "--memory": ("decline", "-m/--memory"),
    "--kernel-memory": ("decline", "--kernel-memory"),
    "--cpus": ("decline", "--cpus"),
    "--cpu-shares": ("decline", "--cpu-shares"),
    "--blkio-weight": ("decline", "--blkio-weight"),
    "--oom-kill-disable": ("decline", "--oom-kill-disable"),
    "--cap-add": ("decline", "--cap-add"),
    "--cap-drop": ("decline", "--cap-drop"),
    "--security-opt": ("decline", "--security-opt"),
    "--cgroup-parent": ("decline", "--cgroup-parent"),
    "-l": ("decline", "-l/--label"),
    "--label": ("decline", "-l/--label"),
    "--log-driver": ("decline", "--log-driver"),
    "--log-opt": ("decline", "--log-opt"),
    "-a": ("decline", "-a/--attach"),
    "--attach": ("decline", "-a/--attach"),
    "--stop-signal": ("decline", "--stop-signal"),
    "--stop-timeout": ("decline", "--stop-timeout"),
    "--isolation": ("decline", "--isolation"),
    "--mac-address": ("decline", "--mac-address"),
    "--ip": ("decline", "--ip"),
    "--ip6": ("decline", "--ip6"),
    "--link": ("decline", "--link"),
    "--network-alias": ("decline", "--network-alias"),
    "--volume-driver": ("decline", "--volume-driver"),
    "--volumes-from": ("decline", "--volumes-from"),
    "--cidfile": ("decline", "--cidfile"),
    "--health-cmd": ("decline", "--health-*"),
    "--health-interval": ("decline", "--health-*"),
    "--health-retries": ("decline", "--health-*"),
    "--health-timeout": ("decline", "--health-*"),
    "--health-start-period": ("decline", "--health-*"),
}

EXEC_FLAGS: FlagSpec = {
    "-i": ("drop", ""),
    "--interactive": ("drop", ""),
    "-t": ("drop", ""),
    "--tty": ("drop", ""),
    "-d": ("decline", "-d/--detach"),
    "--detach": ("decline", "-d/--detach"),
    "-e": ("passv", "-e"),
    "--env": ("passv", "-e"),
    "-u": ("passv", "-u"),
    "--user": ("passv", "-u"),
    "-w": ("passv", "-w"),
    "--workdir": ("passv", "-w"),
    "--env-file": ("decline", "--env-file"),
    "--privileged": ("decline", "--privileged"),
    "--detach-keys": ("decline", "--detach-keys"),
}

PULL_FLAGS: FlagSpec = {
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "--platform": ("passv", "-a"),
    "-a": ("decline", "-a/--all-tags"),
    "--all-tags": ("decline", "-a/--all-tags"),
    "--disable-content-trust": ("drop", ""),
}

BUILD_FLAGS: FlagSpec = {
    "-t": ("passv", "-t"),
    "--tag": ("passv", "-t"),
    "-f": ("passv", "-f"),
    "--file": ("passv", "-f"),
    "--build-arg": ("passv", "--build-arg"),
    "--target": ("passv", "--target"),
    "-o": ("passv", "-o"),
    "--output": ("passv", "-o"),
    "--platform": ("passv", "-a"),
    "--no-cache": ("pass", "--no-cache"),
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "-v": ("pass", "-v"),
    "--verbose": ("pass", "-v"),
    "--compress": ("drop", ""),
    "--force-rm": ("drop", ""),
    "--rm": ("drop", ""),
    "--progress": ("drop", ""),
    "--pull": ("decline", "--pull"),
    "--network": ("decline", "--network"),
    "--secret": ("decline", "--secret"),
    "--ssh": ("decline", "--ssh"),
    "--label": ("decline", "--label"),
    "--add-host": ("decline", "--add-host"),
    "--iidfile": ("decline", "--iidfile"),
    "--cache-from": ("decline", "--cache-from"),
    "--cache-to": ("decline", "--cache-to"),
    "--no-cache-filter": ("decline", "--no-cache-filter"),
    "--cgroup-parent": ("decline", "--cgroup-parent"),
    "--shm-size": ("decline", "--shm-size"),
    "--squash": ("decline", "--squash"),
    "--ulimit": ("decline", "--ulimit"),
    "--isolation": ("decline", "--isolation"),
    "--security-opt": ("decline", "--security-opt"),
    "-m": ("decline", "-m/--memory"),
    "--memory": ("decline", "-m/--memory"),
    "--provenance": ("decline", "--provenance"),
    "--sbom": ("decline", "--sbom"),
    "--attest": ("decline", "--attest"),
    "--check": ("decline", "--check"),
    "--call": ("decline", "--call"),
    "--builder": ("decline", "--builder"),
    "--metadata-file": ("decline", "--metadata-file"),
    "--load": ("decline", "--load"),
    "--push": ("decline", "--push"),
    "--allow": ("decline", "--allow"),
    "--cgroupns": ("decline", "--cgroupns"),
}

PS_FLAGS: FlagSpec = {
    "-a": ("take", "all"),
    "--all": ("take", "all"),
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "--filter": ("decline", "--filter"),
    "--format": ("decline", "--format"),
    "-n": ("decline", "-n/--last"),
    "--last": ("decline", "-n/--last"),
    "-l": ("decline", "-l/--latest"),
    "--latest": ("decline", "-l/--latest"),
    "-s": ("decline", "-s/--size"),
    "--size": ("decline", "-s/--size"),
    "--no-trunc": ("decline", "--no-trunc"),
}

IMAGES_FLAGS: FlagSpec = {
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "-a": ("drop", ""),
    "--all": ("drop", ""),
    "--digests": ("decline", "--digests"),
    "--filter": ("decline", "--filter"),
    "--format": ("decline", "--format"),
    "--no-trunc": ("decline", "--no-trunc"),
}

RM_FLAGS: FlagSpec = {
    "-f": ("drop", ""),
    "--force": ("drop", ""),
    "-v": ("drop", ""),
    "--volumes": ("drop", ""),
    "-l": ("drop", ""),
    "--link": ("drop", ""),
}

CP_FLAGS: FlagSpec = {
    "-a": ("drop", ""),
    "--archive": ("drop", ""),
    "-L": ("drop", ""),
    "--follow-link": ("drop", ""),
    "-q": ("drop", ""),
    "--quiet": ("drop", ""),
}

KILL_FLAGS: FlagSpec = {
    "-s": ("passv", "-s"),
    "--signal": ("passv", "-s"),
}

STOP_FLAGS: FlagSpec = {
    "-t": ("decline", "-t/--time"),
    "--time": ("decline", "-t/--time"),
}

SEARCH_FLAGS: FlagSpec = {
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "-l": ("passv", "-l"),
    "--limit": ("passv", "-l"),
    "--filter": ("decline", "--filter"),
    "--format": ("decline", "--format"),
    "--no-trunc": ("decline", "--no-trunc"),
}

PUSH_FLAGS: FlagSpec = {
    "-q": ("pass", "-q"),
    "--quiet": ("pass", "-q"),
    "--disable-content-trust": ("drop", ""),
    "-a": ("decline", "-a/--all-tags"),
    "--all-tags": ("decline", "-a/--all-tags"),
}


def expand_flag(args: list[str], i: int, spec: FlagSpec) -> int:
    """Split `-it` and `-xVAL` in place; returns where the scan resumes.

    Only an arg in flag position reaches here, so a `-it` inside a `run`
    command's args is never touched.
    """
    chars = args[i][1:]
    if all(f"-{c}" in spec and spec[f"-{c}"][0] not in VALUE_ACTIONS for c in chars):
        args[i : i + 1] = [f"-{c}" for c in chars]
        return i
    head = f"-{chars[0]}"
    if spec.get(head, ("",))[0] in VALUE_ACTIONS:
        args[i : i + 1] = [head, chars[1:]]
        return i
    return i + 1


def walk_flags(
    args: list[str],
    spec: FlagSpec,
    interspersed: bool = True,
) -> tuple[list[str], list[str], dict[str, str]]:
    """Docker's option rule, pflag-style: flags anywhere before a `--`.

    Verbs that pass a command onward (`run`, `exec`) must be non-interspersed -
    after the image/name every arg belongs to the guest process. Returns
    (pd_flags, positionals, captures); network notes print once to stderr.
    """
    pd_flags: list[str] = []
    positionals: list[str] = []
    captures: dict[str, str] = {}
    noted = False
    i = 0
    while i < len(args):
        arg = args[i]
        if arg == "--":
            positionals += args[i + 1 :]
            break
        if not arg.startswith("-") or arg == "-" or (positionals and not interspersed):
            positionals.append(arg)
            i += 1
            continue
        name, eq, value = arg.partition("=")
        if name not in spec and not name.startswith("--") and len(name) > 2:
            i = expand_flag(args, i, spec)
            continue
        action, payload = spec.get(name, ("", ""))
        if action == "":
            raise Declined(f"unsupported flag '{name}' - `docker help` lists this front's verbs")
        if action == "decline":
            raise Declined(f"unsupported flag '{payload or name}'")
        if action in VALUE_ACTIONS and not eq:
            i += 1
            if i >= len(args):
                raise Declined(f"flag '{name}' needs a value")
            value = args[i]
        if action == "pass":
            pd_flags.append(payload)
        elif action == "passv":
            pd_flags += [payload, value]
        elif action == "take":
            captures[payload] = ""
        elif action == "takev":
            captures[payload] = value
        elif action in ("note", "notev") and not noted:
            noted = True
            print(HOST_NET_NOTE, file=sys.stderr)
        i += 1
    return pd_flags, positionals, captures


def tr_pull(args: list[str], is_installed: IsInstalled, alias_of: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, PULL_FLAGS)
    if not pos:
        raise Declined("docker pull needs an image: `docker pull alpine`")
    name = alias_of(pos[0])
    if is_installed(name):
        # docker pull refreshes an image it already has; `reset` re-pulls the
        # container's recorded image ref, where `install` would only fail on the
        # name (proot-distro@f8abdd9 proot_distro/commands/reset.py).
        quiet = ["-q"] if "-q" in flags else []
        return [Step(["reset", *quiet, name])]
    return [Step(["install", *flags, *pos])]


def tr_run(args: list[str], is_installed: IsInstalled, alias_of: RefAlias) -> list[Step]:
    """install-if-missing, run, and remove - docker run's lifecycle in pd steps."""
    flags, pos, caps = walk_flags(args, RUN_FLAGS, interspersed=False)
    if not pos:
        raise Declined("docker run needs an image: `docker run <image> [command]`")
    image, cmd = pos[0], pos[1:]
    if caps.get("network") not in (None, "host"):
        raise Declined(
            f"docker run --network {caps['network']}: only 'host' exists - a Space shares the device's network",
        )
    name = caps.get("name") or alias_of(image)
    steps: list[Step] = []
    if is_installed(name):
        if caps.get("pull") == "always":
            raise Declined(
                "docker run --pull=always: an installed container is not re-pulled "
                f"- `docker rm {name}` and pull again",
            )
    else:
        if caps.get("pull") == "never":
            raise Declined(
                f"image '{image}' is not installed and --pull=never was given",
            )
        install = ["install", image]
        if caps.get("name"):
            install += ["--name", name]
        if caps.get("platform"):
            install += ["-a", caps["platform"]]
        if "quiet" in caps:
            install += ["-q"]
        steps.append(Step(install))
    steps.append(Step(["run", name, *flags, "--", *cmd]))
    if "rm" in caps:
        steps.append(Step(["remove", name], cleanup=True))
    return steps


def tr_build(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, BUILD_FLAGS)
    return [Step(["build", *flags, *pos])]


def tr_push(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, PUSH_FLAGS)
    if not pos:
        raise Declined("docker push needs an image: `docker push me/img:tag`")
    return [Step(["push", *flags, *pos])]


def tr_images(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, IMAGES_FLAGS)
    if pos:
        raise Declined("docker images takes no arguments - `docker images -q` names only")
    return [Step(["list", "--image", *flags])]


def tr_ps(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, caps = walk_flags(args, PS_FLAGS)
    if pos:
        raise Declined("docker ps takes no arguments")
    if "all" in caps:
        return [Step(["list", *flags])]
    return [Step(["ps", *flags])]


def tr_rm(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    _flags, pos, _caps = walk_flags(args, RM_FLAGS)
    if not pos:
        raise Declined("docker rm needs at least one container")
    return [Step(["remove", name]) for name in pos]


def tr_rmi(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    _flags, pos, _caps = walk_flags(args, RM_FLAGS)
    if not pos:
        raise Declined("docker rmi needs at least one image")
    return [Step(["remove", "--image", ref]) for ref in pos]


def tr_cp(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    _flags, pos, _caps = walk_flags(args, CP_FLAGS)
    if len(pos) != 2:
        raise Declined("docker cp needs `docker cp <source> <destination>`")
    return [Step(["copy", "-r", *pos])]


def tr_exec(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, EXEC_FLAGS, interspersed=False)
    if not pos:
        raise Declined("docker exec needs a container: `docker exec <name> <command>`")
    if len(pos) == 1:
        raise Declined(
            f"docker exec {pos[0]} needs a command - a shell is `docker exec {pos[0]} sh`",
        )
    return [Step(["login", pos[0], *flags, "--", *pos[1:]])]


def tr_kill(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, KILL_FLAGS)
    if not pos:
        raise Declined("docker kill needs at least one container")
    return [Step(["kill", *flags, name]) for name in pos]


def tr_stop(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    _flags, pos, _caps = walk_flags(args, STOP_FLAGS)
    if not pos:
        raise Declined("docker stop needs at least one container")
    return [Step(["kill", name]) for name in pos]


def tr_search(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    flags, pos, _caps = walk_flags(args, SEARCH_FLAGS)
    if not pos:
        raise Declined("docker search needs a term: `docker search alpine`")
    return [Step(["search", *pos, *flags])]


def tr_login(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    print(LOGIN_NOTE)
    return []


def tr_version(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    print(VERSION)
    return []


def tr_help(args: list[str], _inst: IsInstalled, _alias: RefAlias) -> list[Step]:
    print(HELP)
    return []


VERBS = {
    "pull": tr_pull,
    "run": tr_run,
    "build": tr_build,
    "push": tr_push,
    "images": tr_images,
    "ps": tr_ps,
    "rm": tr_rm,
    "rmi": tr_rmi,
    "cp": tr_cp,
    "exec": tr_exec,
    "kill": tr_kill,
    "stop": tr_stop,
    "search": tr_search,
    "login": tr_login,
    "logout": tr_login,
    "version": tr_version,
    "info": tr_version,
    "help": tr_help,
}


def translate(
    argv: list[str],
    is_installed: IsInstalled,
    alias_of: RefAlias,
) -> list[Step]:
    """One docker command line to the pd invocations that carry it out.

    `is_installed`/`alias_of` are pd's `container_is_installed`/`derive_alias`,
    injected so the mapping is checkable with the engine absent. A `Declined`
    is the user's answer, not a crash.
    """
    if not argv or argv[0] in ("-h", "--help"):
        print(HELP)
        return []
    verb, args = argv[0], argv[1:]
    if verb in ("-v", "--version"):
        print(VERSION)
        return []
    if verb.startswith("-"):
        raise Declined(
            f"global flag '{verb}': there is no daemon to configure - `docker help` lists the verbs",
        )
    if any(a in ("-h", "--help", "--usage") for a in args):
        print(HELP)
        return []
    translator = VERBS.get(verb)
    if translator is None:
        raise Declined(
            f"docker {verb}: this front maps only what `docker help` lists - the engine underneath answers `pd help`",
        )
    return translator(args, is_installed, alias_of)


def run_step(argv: list[str]) -> int:
    try:
        docker_pd.dispatch(argv)
    except SystemExit as exit_:
        code = exit_.code
        return code if isinstance(code, int) else 1
    return 0


def main(argv: list[str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    if not docker_pd.ensure_proot_distro():
        return 1
    try:
        steps = translate(argv, docker_pd.container_is_installed, docker_pd.alias_of)
    except Declined as refusal:
        print(f"docker: {refusal}", file=sys.stderr)
        return 1
    status = 0
    for step in steps:
        if status and not step.cleanup:
            return status
        try:
            code = run_step(step.argv)
        except ImportError as broken:
            print(
                f"docker: proot-distro is installed but incomplete ({broken})",
                file=sys.stderr,
            )
            return 1
        status = status or code
    return status


if __name__ == "__main__":
    sys.exit(main())
