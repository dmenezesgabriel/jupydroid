# ADR-0182 — The gnu side's console scripts are answered by live-synced wrappers, not by PATH

Status: accepted

## Context

ADR-0166 split a Space's interpreters: the kernel runs glibc CPython, the terminal's `python3`
stays musl, and the two see different env (`PYTHONUSERBASE`, `LD_PRELOAD`, PATH order). A `%pip
install streamlit` in a cell writes `pkgs-gnu/bin/streamlit` — shebang
`#!/opt/gnu/python/bin/python3.12` — while the terminal's PATH names the musl `pkgs/bin` and
never `pkgs-gnu/bin`. So the command a framework's docs lead with is `not found`, and the
failure does not end at name resolution: run by full path the script still dies, because the
musl `PYTHONUSERBASE` shadows glibc's user site and the musl preloads enter the glibc process.
Measured alternatives:

- **`pkgs-gnu/bin` on PATH as-is** resolves the name but runs the script under the musl env —
  the measured `ModuleNotFoundError`. PATH cannot carry an env.
- **A `jupydroid-gnu <cmd>` prefix** answers `jupydroid-gnu streamlit run`, never `streamlit
  run` verbatim — the complaint the item exists to fix.
- **Syncing wrappers at terminal spawn** leaves a terminal that was already open while the
  install ran permanently stale; the demo opens its terminal before the cell and relies on the
  name resolving mid-session.

No neighbour bridges two interpreters because none splits them — the gap is ours alone
(vscode-jupyter's interpreter selection is global, termux has one toolchain).

## Decision

Each file `pkgs-gnu/bin` gains a same-named `#!/bin/sh` wrapper in `SpaceDirs.gnuBin`
(`GnuConsoleScriptBridge`): a regular file that `exec`s the real script under the glibc half of
the env split — `SpaceKernelSpec.gnuKernelEnv`'s `LD_PRELOAD` plus `PYTHONUSERBASE=/pkgs-gnu`
and `PATH=/pkgs-gnu/bin:$PATH`, pinned equal to what the kernelspec writes by test. The mirror
dir sits on PATH after `/pkgs/bin`, so a musl-side install still shadows a gnu one.

The bridge syncs once when the Space's server starts and keeps a `FileObserver` on
`pkgs-gnu/bin` for the run — inotify hears the kernel's proot writes, pip's burst conflated —
so a `%pip` finishing while a terminal is open resolves on the next typed command, and
uninstall removes the stale wrapper. Wrappers are generated files in the space dir: a stop and
relaunch finds them still on disk, needing no resync to resolve.

## Consequences

- `streamlit run`, `gradio app.py`, `uvicorn main:app`, `flask run` work verbatim, by name,
  under the interpreter that installed them.
- The terminal's `python3` stays musl — the bridge mirrors console scripts, not the
  interpreter, preserving ADR-0166's split.
- Registered environments are bridged by their own activation rather than by this mirror: a
  project's `.venv` gets a wrapper dir of its own, put on PATH when the terminal enters its folder
  (ADR-0195). `kernel_env_run gnu` still covers the explicit case.
- A deleted `pkgs-gnu/bin` entry leaves its wrapper until the next sync tick — the wrapper then
  fails `not found` on the real script, an honest error.
