# ADR-0196 — A bare pip install in a Space's terminal is told which Python took it

Status: accepted
Date: 2026-12-05

## Context

A Space's terminal `pip` is the image's musl interpreter and writes the musl user base `/pkgs`;
a notebook's kernel is the gnu payload and imports from `/pkgs-gnu` ([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md),
[ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)).
`pip install tabulate` in the terminal prints `Successfully installed`, and the next cell's
`import tabulate` fails; `jupydroid-env pip` is the command for the kernel, and nothing told a
person it existed. [ADR-0195](0195-a-projects-environment-activates-itself-in-the-terminal-by-wrapping-its-own-executables.md)
answers the same complaint inside a project; outside one, bare `pip` must keep its meaning.

The neighbours solve it by activating an environment rather than by noticing the install: VS Code's
Python extension injects the selected interpreter into a terminal (`vscode-python@f4c86e4f5f7c
src/client/terminals/activation.ts`), IntelliJ prepends the SDK's activation script
(`intellij-community@406a27a8da07 python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt`),
and vscode-jupyter moves `!pip` into the kernel with a `%pip` Quick Fix
(`vscode-jupyter@f01d80ca0aa0 src/standalone/intellisense/diagnosticsProvider.ts`). conda and pyenv
mark a state in the prompt or print a version notice from a shim; none prints a post-install
wrong-interpreter notice, because none has two interpreters to cross.

## Decision drivers

- pip's own output, arguments and exit code pass through unchanged.
- The notice appears only where it helps: an install or uninstall that changed the user base, a
  terminal that will show it, a Space whose kernel is not that pip's interpreter.
- Nothing per-command, per-package or per-process may grow.

## Options considered

| Option | Pro | Con |
|---|---|---|
| A `pip` wrapper in a PATH directory | Simple, applies to scripts too | `/pkgs/bin` is first on the terminal's PATH and is the user base itself (`SpaceRuntime.environment`); a wrapper elsewhere loses, one in `/pkgs/bin` is a file pip owns, and a script would get the notice |
| A `sitecustomize` in the musl interpreter | Runs for `pip` however spelled | Runs in every Python process, including the scripts this must not change, and gives no clean "pip finished" point |
| **An interactive-shell `pip` function** | Exists only in a terminal, sees `pip`'s exit code, never changes scripts or `python3 -m pip` | Must parse the first argument; a global option before the subcommand (`pip -q install`) is not noticed |

## Decision

`space-tools/pip-hint.sh` is installed beside the project hook and sourced by it in every
interactive shell. It defines `pip()`:

- The first argument must be `install` or `uninstall`; anything else runs `command pip "$@"` and
  returns its status, so `--version`, `list`, `show`, `help`, `download` and `pip -q …` print
  nothing extra.
- The notice is enabled only when `JUPYDROID_PIP_HINT` is not `0`, the app's
  `JUPYDROID_DEFAULT_KERNEL_IS_GNU` is `1` (read once per Space from the default kernelspec's
  `argv[0]`), `VIRTUAL_ENV` is empty (an activated project's pip is the kernel's), and stdout is a
  terminal. A script, a pipe or a redirected stdout never gets it - the shipped `pip install uv
  >uv-pip.txt` flow is that shape.
- Around an enabled install the notice records the user base's site-packages mtime with
  `stat -c %y` (second-resolution `%Y` missed an install that finished inside the same second) and
  after `command pip "$@"` compares it; only a change prints.
- Two lines go to stderr, after pip finishes: `That installed into the terminal's Python, not the
  notebook's kernel.` (or `uninstalled from`) and `Run: jupydroid-env pip <subcommand and the
  person's arguments>`, quoted so it pastes as it reads. pip's stdout, stderr and status are
  untouched.

`JUPYDROID_DEFAULT_KERNEL_IS_GNU` joins the derived variable set, computed from the same spec the
server starts - a person-set value could make the notice lie.

## Consequences

- The complaint is answered at the moment it is met, for the command people actually type, without
  changing what `pip` means to a script or to `python3 -m pip`.
- An install whose only change is overwriting the same version's files (`pip install
  --force-reinstall`) may leave the directory's mtime unchanged and print no notice; the notice is
  about "something was added or removed", which is the case that surprises.
- `pip -q install …` and other global-option-first spellings are not noticed; the rule is the
  subcommand first, which is how the documentation and the complaint spell it.
- The cell's own `ModuleNotFoundError` note is deliberately a separate item: it is a different
  surface with different evidence, and merging the two would hide which one failed.
- The thing a future reader will be tempted to "fix" is bare `pip` itself. Making it the kernel's
  pip is ADR-0192's forbidden change; the notice exists because the two must stay different.
