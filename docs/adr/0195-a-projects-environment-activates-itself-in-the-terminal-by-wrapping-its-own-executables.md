# ADR-0195 — A project's environment activates itself in the terminal by wrapping its own executables

Status: accepted
Date: 2026-12-05

## Context

`jupydroid-env create <project>` makes `<project>/.venv` with the gnu interpreter and registers it
as the project's kernel ([ADR-0178](0178-a-spaces-project-environments-are-created-and-registered-by-one-script-the-panel-and-the-terminal-share.md)),
but the terminal never bridges it: [ADR-0182](0182-gnu-console-scripts-are-answered-by-live-synced-wrappers-not-by-path.md)
mirrors `pkgs-gnu/bin`, and its consequences said registered environments are not bridged at all.
So inside the project a person types `.venv/bin/pip`, and bare `pip` installs into the terminal's
musl user base, which the project's kernel never imports ([ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)).

Desktop products solve this by activating an environment when the terminal opens: IntelliJ
prepends the selected SDK's activation script (`intellij-community@406a27a8da07
python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt`), and
VS Code's Python extension injects the selected interpreter's environment into a new terminal with
`terminal.activateEnvironment`, marks the prompt, and names the shells whose prompt it cannot mark
(`vscode-python@f4c86e4f5f7c src/client/terminals/envCollectionActivation/service.ts`,
`indicatorPrompt.ts`). A Space has one terminal that visits many project folders, so the trigger
here has to be the directory, not the terminal.

What the image's shells offer was measured, not assumed:

- busybox `ash` (the default terminal shell) reads `ENV` for an interactive, non-login shell, and
  `command cd` works inside a shell function - so a `cd` function is a usable hook.
- Alpine's `zsh 5.9` sources `/etc/zsh/zshrc.d/*.zsh` from its own `/etc/zsh/zshrc` for interactive
  shells, and `chpwd` fires on every directory change (`add-zsh-hook chpwd`).
- A plain `source .venv/bin/activate` exports PATH alone, and ADR-0182 measured what that yields:
  the venv's `/opt/gnu/python` script runs under the terminal's musl `LD_PRELOAD` and user base and
  fails. Exporting the gnu environment to the whole shell is the contamination ADR-0166 forbids -
  `apk`, `busybox` and the musl `python3` would run under a glibc preload.

## Decision drivers

- A project environment is gnu; only its own executables may see the gnu half.
- One terminal, many folders: activation follows `cd`, and leaving restores what was there.
- A person must be able to see it and turn it off, and a script or a pipe must never get it.
- Nothing per-package, per-command or per-shell may grow: one wrapper shape, one hook file, the
  shells' own extension points.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Export the venv's `PATH` (the conventional `activate`) | Familiar, one file | Measured broken: the gnu scripts run under the musl env (ADR-0182) |
| Export the whole gnu environment while inside | Every name works | `apk`, `busybox`, `jupyter` and the musl `python3` run under the glibc preload (ADR-0166) |
| A shell function per command (`pip`, `python`) | Small | Console scripts (`streamlit`, `uvicorn`) still resolve through PATH and fail; every new command is a new function |
| **A wrapper per executable in the environment's `bin`, on PATH while inside** | Every name the environment has works; nothing else is touched; the same shape ADR-0182 already ships | A generated directory to keep in sync |
| A prompt-time resync (PS1 command substitution / `precmd`) | Always current | A subshell or hook on every prompt for a property that only changes on install |

## Decision

**The environment's own `bin` is mirrored into `<project>/.venv/.jupydroid/bin`, one `#!/bin/sh`
wrapper per executable, and that directory is put first on the terminal's PATH when the shell enters
the project.** Each wrapper `exec`s its real script under the gnu half of the split - the same
values `SpaceKernelSpec.gnuKernelEnv` writes: `LD_PRELOAD` the payload's shm-sem shim where present,
`PYTHONFAULTHANDLER=1`, `PYTHONUSERBASE=/pkgs-gnu`, `PROOT_SIGSYS_ENOSYS=1` - while PATH keeps the
terminal's, with the environment's `bin` first. `pip` and `pip3` are not `exec`ed: their wrapper
runs the real pip, then `jupydroid-env sync` again, so a console script the install just wrote is
wrapped for the next command; the wrapper preserves pip's status.

`jupydroid-env sync <environment>` is the one writer of that directory (create calls it too). It
refuses an environment whose `pyvenv.cfg` `home` is not under `/opt/gnu`, because a musl venv
already inherits the terminal's env and the gnu half would be the contamination ADR-0166 forbids.
It removes a wrapper whose script is gone, and only files carrying its marker.

The hook is `usr/local/share/jupydroid/project-env.sh`, installed on every Space start and named by
`SpaceRuntime.environment`'s `ENV` for `ash`. zsh gets the same file through
`etc/zsh/zshrc.d/jupydroid-project-env.zsh`, a drop-in the distro's own `/etc/zsh/zshrc` reads for
interactive shells; no shell's rc is edited. The hook finds the nearest ancestor of `$PWD` (itself
included) holding `.venv/pyvenv.cfg` with a gnu `home`, runs the sync, prepends the mirror to PATH,
and prefixes `PS1`/`PROMPT` with `(<project>) `. Leaving removes just the mirror entry it added (or
restores the path it saved when the mirror is no longer the prefix) and restores the prompt.

`JUPYDROID_PROJECT_ENV=0`, set through the Space's existing **Environment variables** setting,
turns it off; a non-interactive shell loads no hook at all - `ENV` is read by an interactive `ash`
alone, and the zsh drop-in only by interactive zsh - so a script or a pipe never activates.

**This amends ADR-0182's registered-environments line:** a project environment is bridged, by its
own activation, not by the `pkgs-gnu/bin` mirror.

## Consequences

- Inside a project, `pip` installs for the kernel the folder's notebook starts, and `python` is the
  environment's; outside, bare `pip` stays the system's (ADR-0192) and the flow that reads
  `/pkgs/bin/uv` from it is untouched.
- A name the environment's own `bin` holds shadows the image's while it is active - the venv's
  `jupyter` included, exactly as a virtualenv's activation would; leaving restores the image's.
  `apk` and `busybox` are not in a venv, so they are never shadowed, and the musl `python3` is the
  image's again the moment the folder is left.
- Activation costs one `jupydroid-env sync` when entering a project and a few `stat`s on every
  other `cd`; the tablet's numbers are in the item's evidence and under the demo's commit. A
  future reader may remove the sync on re-entry for speed - then a wrapper written after the last
  enter answers for a script the environment has replaced.
- The thing a future reader will be tempted to "fix" is the wrapper dir: `source
  .venv/bin/activate` looks simpler and is measured broken (ADR-0182), and exporting the gnu env
  once for the whole shell breaks `apk` and `busybox` (ADR-0166).
- A musl environment made by hand is deliberately not activated; it is the system's Python and its
  `bin` already runs under the env it was made with.
