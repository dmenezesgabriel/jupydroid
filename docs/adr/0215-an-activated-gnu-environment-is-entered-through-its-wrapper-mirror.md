# ADR-0215 — An activated gnu environment is entered through its wrapper mirror, and named once

Status: accepted
Date: 2026-12-09

## Context

ADR-0195 made a project's environment activate on `cd`: `jupydroid-env sync` writes one
`#!/bin/sh` wrapper per executable under `<env>/.jupydroid/bin`, that directory goes first on
`PATH`, and each wrapper runs its script under the gnu half of the env split
(`PROOT_SIGSYS_ENOSYS=1`, `PYTHONUSERBASE=/pkgs-gnu`, the payload's `LD_PRELOAD`). Its
consequences called a plain `source .venv/bin/activate` "measured broken" and left it there.

Measured from the published build (GAP-246, `SM-X216B`): a person in `~/test-123` sourced
`.venv/bin/activate` and typed `ipython`. Three things happened, and none of them was the one the
report guessed.

- **SIGSYS.** CPython 3.12's own `activate` puts `$VIRTUAL_ENV/bin` ahead of the mirror, so
  `ipython` resolved to the environment's raw glibc console script, started with the terminal's musl
  environment. The interpreter died of the refused system call; the probe named it **`faccessat2`,
  arm64 439** (`si_code=1`, `SYS_SECCOMP`), which ADR-0166 answers only for a process whose
  environment says `PROOT_SIGSYS_ENOSYS`.
- **`~/.ipython` "not writable".** IPython 9.16.1 warns only when the directory exists and
  `os.access(W_OK)` is false. It is a 0700 directory owned by the app: the check was the lie.
  `tools/proot/patches/*`'s arm64 table has no `[439]` row, so proot neither translates
  `faccessat2` nor performs it, and glibc cannot fall back on a `SIGSYS`. Every `os.access` inside
  a Space answers for a path the kernel cannot see.
- **`((.venv) )`.** CPython 3.12 fills its prompt template with `(.venv) ` (`context.prompt = '(%s) '
  % prompt`) and the template wraps that in another pair. 3.13 fixed it by keeping the prompt bare.

The user act that produced all three is the one every Python tutorial teaches, so it has to work;
telling people to rely on the `cd` hook instead is not an answer.

## Decision drivers

- The activation must be the mirror, whichever way a person activates: `cd` or `source`.
- Nothing per-package, per-command or per-shell: one block, written once, in the file the
  environment already has.
- The prompt names the environment once, on the shells the image ships.
- A gnu half must reach only the environment's own executables - exporting it to the shell breaks
  `apk` and `busybox` (ADR-0166).

## Options considered

| Option | Pro | Con |
|---|---|---|
| `activate`'s PATH line prepended with the mirror, plus a prompt repair, written by `jupydroid-env sync` | The user act works; the mirror stays the one activation; `deactivate` restores `_OLD_VIRTUAL_PATH` unchanged | jupydroid now edits a file `venv` generated |
| `VIRTUAL_ENV_DISABLE_PROMPT=1` in the Space's env, project mark as the only name | Covers hand-made venvs too | Removes the name for a folder the hook does not mark; needs a zsh-startup fix; a bigger UX change than the report |
| Set `PROOT_SIGSYS_ENOSYS=1` on the terminal's whole tree | One line; covers by-path runs | Musl loses `sigsys.log` there, and the glibc child still runs under the musl user base and preloads - the contamination ADR-0166 forbids |
| Add `[439] = PR_faccessat2` to proot's arm64 table and rebuild | `faccessat2` would be translated | A rebuilt tracer, and it still does not answer the trap; the flag is what makes glibc fall back to `faccessat`, which proot translates |
| A SIGSYS handler in a glibc preload | No tracer change | Delivery to glibc was measured fatal under threads (ADR-0166); the probe only survives single-threaded |

## Decision

**`jupydroid-env sync` appends one marked block to the environment's own `bin/activate`.** Sourcing
it puts `.jupydroid/bin` ahead of `$VIRTUAL_ENV/bin` (unless it is already first), and repairs
CPython 3.12's doubled prompt to a single name (the repair only matches the doubled shape, so
3.13+ is left alone). Both edits are idempotent: a second `sync` finds the marker and returns. The
block is the same mechanism ADR-0195 already relies on, not a second one: the mirror is the
activation, and `activate` now reaches it.

`sync` still refuses a musl environment, and by-path execution of a gnu interpreter
(`./.venv/bin/python`) stays unsupported: it is not an activation, and the mirror answers names.

## Consequences

- `source .venv/bin/activate; ipython` runs the interpreter under the gnu half: the tracer answers
  `faccessat2` with `-ENOSYS`, glibc falls back to `faccessat` (which proot translates), and
  `os.access` becomes truthful - so IPython writes `~/.ipython` instead of a temp profile.
- The prompt reads `(.venv) ` once, and the project's `(<project>) ` mark may sit beside it; they
  name different things and neither is doubled.
- The mirror answers every name the environment has, even though `activate` itself prepended
  `$VIRTUAL_ENV/bin`: the wrapper carries the gnu half, and the raw script does not run.
- `sync`'s own timestamp is refreshed after the rewrite (`touch` on the mirror), so the `cd` hook
  does not resync on every `cd` because the activation file is newer than the mirror.
- A shell that already had the hook's copy of the mirror behind `bin` keeps one duplicate behind
  it; harmless, bounded, and restored with the rest of `PATH` by `deactivate`.
- A venv `venv --upgrade` rewrites `activate`; the next sync appends the block again.
- Hand-made musl venvs keep CPython 3.12's doubled prompt: they are not jupydroid's environments
  and `sync` does not touch them (ADR-0166). A user who wants that repaired can create the
  environment with `jupydroid-env create`.
