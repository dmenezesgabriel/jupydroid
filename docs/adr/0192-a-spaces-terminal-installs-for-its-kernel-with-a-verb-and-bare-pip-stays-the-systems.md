# ADR-0192 — A Space's terminal installs for its kernel with a verb, and bare `pip` stays the system's

Status: accepted
Date: 2026-12-05

## Context

[ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md) split a Space
between two interpreters: cells run the glibc payload (`/opt/gnu/python/bin/python3.12`,
`PYTHONUSERBASE=/pkgs-gnu`), the server and the terminal run the image's musl `python3`
(`PYTHONUSERBASE=/pkgs`). Nothing may share one user base, because a `musllinux` extension loads
`libc.musl-aarch64.so.1` and a `manylinux` one does not.

The complaint that followed is the user's, not a test's: `pip install tabulate` in the terminal
reports success — `Successfully installed tabulate-0.10.0` — and the cell below it answers
`ModuleNotFoundError: No module named 'tabulate'`. The two commands are both `pip`, and they are
different pips.

Three neighbouring products answer the same complaint by keeping the terminal on the interpreter
the notebook runs: IntelliJ activates the selected SDK's environment before the shell starts
(`intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5 python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt`
`customizeExecOptions`); JupyterLab's terminal inherits the server's environment
(`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12 packages/services/src/terminal/manager.ts`),
which is the default kernel's interpreter there; vscode-jupyter moves the install into the kernel
with `%pip` and offers it as the Quick Fix for `!pip`
(`vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155 src/standalone/intellisense/diagnosticsProvider.ts`).
None of them has a per-kernel pip command, because none of them has two interpreters to cross.

Activation is what this Space cannot copy: an activation script sets one environment for a shell,
and here the shell's own `python3` must stay musl — `SHELL`, `!` escapes, `apk`, and the
documented `python3 -m venv` route all depend on it
([ADR-0182](0182-gnu-console-scripts-are-answered-by-live-synced-wrappers-not-by-path.md) already
says the terminal's `python3` stays musl). And running the payload by path does not work either:
the terminal's `PYTHONUSERBASE=/pkgs` shadows the glibc user site and the musl `LD_PRELOAD`
enters the glibc process — ADR-0182 measured exactly that on a console script run by full path.

Meanwhile bare `pip` must keep meaning what it means. [ADR-0011](0011-install-packages-into-the-spaces-user-site-via-environment.md)'s
measured contract is that an unflagged install lands in the Space's *musl* user base, and a shipped
flow depends on it: `pip install uv` is read as `/pkgs/bin/uv`
(`.maestro/python-environments-in-a-space-uv-from-pip.yaml`).

## Decision drivers

- The install a person types must land where the thing that imports it looks.
- One interpreter's environment must not leak into the other's process (ADR-0166).
- `pip`'s own semantics — `-r`, extras, specifiers, `--index-url` — must not be re-implemented.
- The kernelspec is already written twice from one shape (`SpaceKernelSpec.install`,
  `jupydroid-env`'s `write_spec`); a third copy of the gnu environment would be the drift the
  project already tests against.
- Bare `pip` keeps its measured meaning: a shipped flow reads `/pkgs/bin/uv` from it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Repoint bare `pip` at the gnu interpreter | the complaint's exact command works | breaks ADR-0011's contract and the shipped uv flow, and makes `pip` disagree with `python3 -m pip` in the same shell |
| Put `/pkgs` or `/pkgs-gnu` on both interpreters' paths | no new command | the measured libc contamination ADR-0166 forbids |
| Type the payload's path in the terminal | no code | measured broken: the musl env enters the glibc process (ADR-0182) |
| Activate an environment in the terminal, IntelliJ's shape | verbatim `pip` | the terminal is musl on purpose; activation cannot move one variable per executable |
| A new `/usr/local/bin/gnu-pip` front | one word | adds a name to PATH beside `docker`/`jupydroid-proot`, and the Space's helper is already the tool for its environments |
| A verb on the Space's own helper that runs the kernelspec's interpreter | name already installed and documented; the spec stays the single source of the env; follows the Space's kernel setting | one thing to learn |

## Decision

**The Space's `jupydroid-env` gains `pip`: it runs the default kernelspec's `argv[0]` with
`-m pip` and the rest of the person's arguments, under the spec's own `env` merged over the
process's.** The spec is read from jupyter's own catalogue (`jupyter kernelspec list --json`), so
the image's `python3` and a registered environment are found by the same search order the server
uses, and the environment is the one the kernel starts with — `PYTHONUSERBASE=/pkgs-gnu`,
`LD_PRELOAD` emptied of the musl preloads, `PROOT_SIGSYS_ENOSYS=1` — because it is the same file
`%pip`'s kernel starts from.

The kernel a Space's notebooks start is a setting, so the app exports it as
`JUPYDROID_DEFAULT_KERNEL` on every Space process, resolved on disk exactly as `SHELL` is: the
stored name while its spec is there, else `python3`. A name with no spec is refused with the name
in the message rather than answered with `python3`.

**Bare `pip` is left alone.** It is the musl interpreter's, it installs into `/pkgs`, and the
flow that reads `/pkgs/bin/uv` from it stays true. `KernelPipDeviceTest` measures that side too:
bare `pip install tabulate` lands in `/pkgs`, and the kernel's pip reports no such package. The
two names say which interpreter they mean.

## Consequences

- `jupydroid-env pip install tabulate` in a terminal, then a cell: `0.10.0` and
  `/pkgs-gnu/lib/python3.12/site-packages/tabulate/__init__.py` — the flow
  `.maestro/space-packages.yaml` asserts exactly that, and `scripts/space-packages-driver.sh`
  proves the install reached neither `/pkgs` nor the image's site-packages.
- A registered environment is installed for with its own `bin/pip` (the route
  `.maestro/python-environments-in-a-space-venv-pip.yaml` ships), not with this verb.
- pip's exit code through proot is still not trustworthy — a tracee killed by `SIGSYS` can report
  0, the note `jupydroid-env` already carries — so the verb is a pass-through and nothing infers
  success from its status.
- The kernelspec remains the one place a kernel's environment is written; the verb is a third
  *reader* and cannot drift from the two writers.
- `JUPYDROID_DEFAULT_KERNEL` is in the derived set: a person's value cannot point the install at a
  kernel their notebooks never run.

**This forbids** repointing bare `pip`, sharing a user base between the interpreters, and restating
the gnu environment anywhere else. The thing a future reader will be tempted to "fix" is bare
`pip` — making it the kernel's pip looks like the shorter answer until the uv flow and ADR-0011's
measurement stop being true.
