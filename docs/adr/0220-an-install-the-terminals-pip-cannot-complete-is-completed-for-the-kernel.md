# ADR-0220 — An install the terminal's pip cannot complete is completed for the kernel

Status: accepted
Date: 2026-12-10

## Context

A Space runs two interpreters that may not share a user base
([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)): the terminal
and the server are the image's musl `python3`, writing `PYTHONUSERBASE=/pkgs`, while cells are the
glibc payload `/opt/gnu/python/bin/python3`, reading `/pkgs-gnu`. Bare `pip` is the musl one
([ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)),
and [ADR-0196](0196-a-bare-pip-install-in-a-spaces-terminal-is-told-which-python-took-it.md) prints
the kernel's command after a bare install that changed the terminal's base.

That notice answers a *successful* install. It does not answer an install the musl interpreter
cannot resolve at all: `pip install streamlit` in a Space's terminal backtracks through streamlit's
releases to 0.8.2 and ends in `ERROR: ResolutionImpossible`. Read on 2026-12-10 with
`scripts/read_wheel_platforms.py`, of streamlit 1.68.0's 18 base dependencies exactly one publishes
no musllinux wheel at any release - `watchdog`, a non-Darwin dependency, 0 of 57 releases - while the
gnu target installs all 18. The interpreter's pip installs wheels only
(`PIP_ONLY_BINARY=:all:`, `app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt`), so no
resolver flag or index setting can make the musl target satisfy a package that ships `manylinux`
wheels alone. The versions pip falls back to want `futures`, `enum-compat`, `tensorflow` or
`aiohttp==3.2.1`, which is why the report's error named packages that are not streamlit's current
dependencies at all.

The neighbours never meet this question: JupyterLab's terminal is started by the server, so its
interpreter *is* the kernel's (`jupyterlab@7f0e690680a7 packages/services/src/terminal/restapi.ts`
`startNew`), and VS Code and IntelliJ activate the chosen interpreter in the terminal before the
shell exists (`vscode-python@f4c86e4f5f7c src/client/terminals/activation.ts`,
`intellij-community@406a27a8da07 python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt`).
This Space's shell must stay musl ([ADR-0182](0182-gnu-console-scripts-are-answered-by-live-synced-wrappers-not-by-path.md)),
so the terminal keeps a pip that cannot install what the notebook can import.

## Decision drivers

- The command a person types must end with the package where the thing that imports it looks.
- A successful install keeps its measured meaning: `pip install uv` lands in `/pkgs`
  ([ADR-0011](0011-install-packages-into-the-spaces-user-site-via-environment.md)), and
  `python3 -m pip` still agrees with `pip`.
- pip's own output and status must not be captured or rewritten.
- One place, no per-package knowledge: the class is "this target cannot have it".

## Options considered

| Option | Pro | Con |
|---|---|---|
| Allow source distributions in the terminal (`PIP_ONLY_BINARY` unset) | `watchdog`'s sdist could build | Installs into `/pkgs`, which a cell cannot import - the complaint ADR-0011 records - and needs a compiler the image does not ship |
| Repoint bare `pip` at the gnu interpreter | the reported command works as typed | Breaks ADR-0011's measured contract and the shipped `pip install uv` flow, and makes `pip` disagree with `python3 -m pip` in one shell |
| Print `jupydroid-env pip …` after a failure | no behaviour change | Guidance where the capability is wanted; the person retypes a command they already ran |
| Detect the failure from pip's message | precise | Needs pip's stderr captured, which loses its colour and breaks ADR-0196's pass-through |
| **Complete a failed install for the kernel, through the existing `jupydroid-env pip` verb** | the same command succeeds and the cell imports it; one decision covers every reason a target cannot resolve | A failure the kernel shares runs twice and prints its error twice |

## Decision

In an interactive terminal, bare `pip` is completed for the kernel when the terminal's Python did
not accomplish the verb:

- **`install`**: a non-zero status means nothing was installed (pip applies an install as one
  transaction), so the same arguments are run again as `jupydroid-env pip install …` - the verb that
  reads the default kernelspec and runs its interpreter under that spec's environment
  ([ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)).
  The exit status returned is that run's.
- **`uninstall`**: when the terminal's user base is unchanged (the same `stat -c %y` the notice
  takes), nothing was removed, so the same arguments are run for the kernel. This half exists
  because of the first: without it the retry could leave a package that bare `pip` cannot remove.
- Before either run, two lines go to stderr in the notice's voice:
  `That could not be installed into the terminal's Python.` /
  `Installing it for the notebook's kernel instead.`, and the uninstall pair. pip's own output is
  not captured.

The gates are ADR-0196's, unchanged and evaluated once: `JUPYDROID_PIP_HINT` not `0`, the app's
`JUPYDROID_DEFAULT_KERNEL_IS_GNU` is `1`, no `VIRTUAL_ENV`, no `__jupydroid_project_environment`,
and stdout is a terminal. A script, a pipe, a redirected stdout, a project's environment and a Space
whose kernel is the musl `python3` behave exactly as before. `JUPYDROID_PIP_HINT=0` turns off both
the notice and the completion.

`space-tools/pip-hint.sh` is rewritten on every Space start (`JupydroidProjectEnv.install`), so a
Space extracted by an earlier APK gains the behaviour without being recreated.

## Consequences

- A successful bare install still lands in `/pkgs` and still prints the kernel's command; only a
  failed one moves.
- A typo, an offline index or a hash mismatch now resolves twice. The second run prints its own
  error, so the person sees pip's real reason for each interpreter and the status is the second's.
- A failure that survives on both interpreters leaves nothing installed in either base.
- A hand-made virtualenv on `PATH` without `VIRTUAL_ENV` is indistinguishable from the image's pip;
  a failed install there is also completed for the kernel, and the two lines say so. Sourcing the
  venv's `activate` sets `VIRTUAL_ENV` and turns it off.
- The device reading is the acceptance: on `SM-X216B`, after `pip install streamlit` succeeds in a
  Space's terminal, a cell prints `streamlit.__version__` and `/opt/gnu/python/bin/python3.12` as
  `sys.executable`; and a `pip uninstall streamlit` in the same terminal makes the cell fail again.
