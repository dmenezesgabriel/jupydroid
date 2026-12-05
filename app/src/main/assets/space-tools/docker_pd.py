#!/usr/bin/env python3
"""The proot-distro engine binding for `docker.py` - installed beside it as
`usr/local/bin/docker_pd.py`, so the front's `import docker_pd` finds it on
`sys.path`'s script entry.

Everything pd-touching lives here and imports lazily: `docker.py`'s translation
is loadable and testable with the engine absent, which is also what lets the
ensure-retry report an absent pd instead of dying on an import.
"""

import importlib.util
import os
import signal
import subprocess
import sys

# proot must resolve to the app's shim so every spawned container is a sibling
# process the app launches - data/space/SocketProotLauncherService.kt.
PROOT_BIN = "/usr/local/bin/jupydroid-proot"

# The version measured end-to-end on the device (pull, build, RUN); the front
# calls pd internals whose names a later release may move, and
# data/space/ProotDistroInstall.kt installs the same spec.
PD_SPEC = "proot-distro==5.10.3"


def container_is_installed(name: str) -> bool:
    from proot_distro.paths import container_is_installed as pd_installed

    return bool(pd_installed(name))


def alias_of(image_ref: str) -> str:
    from proot_distro.helpers.docker import derive_alias

    return str(derive_alias(image_ref))


def ensure_proot_distro() -> bool:
    """proot-distro importable, `pip install`ed once if it is not - the Space's
    start does the same install, so this is the retry where failure would be a
    dead end. True when the engine is there afterwards.
    """
    if importlib.util.find_spec("proot_distro") is not None:
        return True
    subprocess.run(
        [sys.executable, "-m", "pip", "install", "--no-input", PD_SPEC],
        check=False,
    )
    importlib.invalidate_caches()
    if importlib.util.find_spec("proot_distro") is not None:
        return True
    print(
        f"docker: proot-distro is not installed and `pip install {PD_SPEC}` "
        "failed - retry on a network, or `pd` will not exist either",
        file=sys.stderr,
    )
    return False


def dispatch(argv: list[str]) -> None:
    """One pd invocation through pd's own parse-and-run, minus `cli.main()`'s
    `_refuse_nested_proot`: PD_PROOT_BIN makes every proot a command spawns a
    sibling the app launches, so the refusal guards nothing here. Mirrors
    `main()` in proot-distro@f8abdd9 proot_distro/cli.py.
    """
    from proot_distro import cli as _cli
    from proot_distro.commands.help import HELP_COMMANDS, command_help
    from proot_distro.message import crit_error, set_quiet
    from proot_distro.parser import ALIAS_TO_CANONICAL, build_parser, required_args_for

    signal.signal(signal.SIGQUIT, _cli._sigquit_to_keyboard_interrupt)
    os.environ["PD_PROOT_BIN"] = PROOT_BIN
    canonical = ALIAS_TO_CANONICAL.get(argv[0], argv[0])
    _cli._ensure_proot_available(canonical)
    parser = build_parser()
    args, unknown = parser.parse_known_args(argv)
    if getattr(args, "help", False):
        HELP_COMMANDS.get(canonical, command_help)()
        return
    # `run`/`login` declare no positional past their names, so argparse files
    # the post-`--` command tokens as unknown; main() re-parses the part before
    # `--` for a clean unknown list and _split_separator fills run_args after.
    if canonical in ("login", "run") and "--" in argv:
        _, unknown = parser.parse_known_args(argv[: argv.index("--")])
    if unknown:
        bad = unknown[0]
        kind = "unrecognized option" if bad.startswith("-") else "unexpected argument"
        crit_error(f"{kind}: '{bad}'.")
        sys.exit(1)
    for arg_name, error_msg in required_args_for(canonical, args):
        if getattr(args, arg_name, None) is None:
            crit_error(error_msg)
            sys.exit(1)
    _cli._split_separator(canonical, argv, args)
    if canonical not in ("list", "ps") and getattr(args, "quiet", False):
        set_quiet(True)
    _cli._COMMAND_HANDLERS[canonical](args)
