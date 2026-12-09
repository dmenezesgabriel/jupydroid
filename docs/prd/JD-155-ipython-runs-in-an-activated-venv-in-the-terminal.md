# JD-155 — `ipython` runs in a project's activated venv in a Space's terminal

Milestone: `M14` · State: in-progress · Depends on: JD-151 (project environments) · Closes: GAP-246

## Outcome

A person in a Space's terminal can `source .venv/bin/activate` in a project and run `ipython`: the
interpreter answers instead of dying of a refused system call, it writes its profile to
`~/.ipython` instead of a temp directory, and the prompt names the environment once (`(.venv) `).

## What the report shows, and what the code says

The report (`docs/architecture.md` §11 `GAP-246`, and the screenshots the entry names, kept
locally) shows three symptoms in one session in `~/test-123`:

1. the activated prompt reads `((.venv) )`;
2. `IPython dir '/home/jupydroid/.ipython' is not a writable location, using a temp directory`;
3. `[1] 9443 invalid system call ipython` — SIGSYS.

Each has a cause in code that is not the one the report guessed:

**The death is the environment the console script is started in.** `jupydroid-env create` makes a
*gnu* venv, so `.venv/bin/ipython` has a `#!/…/.venv/bin/python` shebang: a glibc tracee. ADR-0166
answers Android's seccomp trap per libc — musl processes carry `libsigsys_report.so`, glibc ones need
`PROOT_SIGSYS_ENOSYS=1` in *their* environment (`GuestPreloadPolicy`, the kernelspec, the
`jupydroid-env` wrappers; `tools/proot/patches/seccomp-sigsys-enosys.patch` reads
`/proc/<pid>/environ` per exec). The terminal is musl, and `source .venv/bin/activate` puts
`$VIRTUAL_ENV/bin` **ahead of** `.venv/.jupydroid/bin` — the mirror whose wrappers carry the gnu
half — so the raw glibc script runs under the terminal's env and the first trapped syscall kills it.

**The prompt is CPython 3.12's, not the hook's.** 3.12's `Lib/venv/__init__.py` sets
`context.prompt = '(%s) ' % prompt` and `Lib/venv/scripts/common/activate` writes
`PS1="("__VENV_PROMPT__") ${PS1:-}"`, so an activated environment is named twice. 3.13 fixed it by
keeping `context.prompt` bare. `project-env.sh`'s own `(<project>) ` mark is a separate label and is
not in the screenshot, because `~/.zshrc` (oh-my-zsh) overwrites `PROMPT` after
`/etc/zsh/zshrc`'s drop-in at startup.

**`~/.ipython` is not "missing".** IPython 9.16.1 warns with exactly this text only on
`os.path.exists(ipdir) and not _writable_dir(ipdir)`: the directory exists and fails
`os.access(W_OK)`. Measured on the tablet: `~/.ipython` is a directory, mode 0700, owned by the app,
and `os.access` answers `False` for it *and for `~` itself* - a lie, since the same shell writes
there. The probe names the syscall behind both symptoms: **`faccessat2`, arm64 439**, with
`si_code=1` (`SYS_SECCOMP`) and `si_arch = AUDIT_ARCH_AARCH64`. glibc 2.41 answers `os.access` with
`faccessat2`; Android traps it; and `tools/proot/patches/*`'s arm64 table has no `[439]` row, so
proot neither translates its path nor performs it - which is why every `os.access` inside a Space is
wrong. `ipython` dies there because a glibc process gets the delivered signal; `python -c` survives
the same call with `False` because glibc's access wrapper answers without a trap on some paths.
Answering the trap with `-ENOSYS` (which the gnu half's `PROOT_SIGSYS_ENOSYS` does) makes glibc fall
back to `faccessat`, which proot *does* translate - so one mechanism answers both.

## Demo

On the arm64 tablet, `scripts/ipython-in-activated-venv-driver.sh` (three flows, evidence kept
locally, gitignored):

1. Cold start; enter base; open a terminal; `mkdir -p ~/test-123` and `jupydroid-env create
   test-123` (the report's project and interpreter).
2. `cd ~/test-123; source .venv/bin/activate` — the prompt reads `(.venv) ` once, `command -v
   ipython` answers the mirror, `python -c` reports `~/.ipython` as a writable directory.
3. `ipython -c 'print(6*7)'` prints `42` and exits 0, with no temp-profile warning and no
   `invalid system call`.
4. The probe `.venv/bin/python ipython-sigsys-probe.py` names the trapped syscall (its handler reads
   `si_syscall`).
5. Kill and relaunch — the project is still activated by `cd`; nothing this item changed is in
   memory.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `vscode-python` | FULL | `src/client/terminals/envCollectionActivation/service.ts`, `…/indicatorPrompt.ts` | Injects the selected interpreter's env into a **new** terminal's environment collection and rewrites `PS1` by hand; it never makes a venv's own `activate` correct, because it owns the terminal. |
| `vscode-jupyter` | PARTIAL | `src/kernels/…`, picking an interpreter for kernels | Kernel-side interpreter selection; the terminal inherits the workspace's activated env from `vscode-python`. |
| `intellij-community` | FULL | `python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt` | Prepends the SDK's activation script to the shell it spawns (`JEDITERM_SOURCE`), i.e. it also owns the terminal rather than the venv. |
| `jupyterlab` | ABSENT | `packages/terminal-extension/src/…` | A terminal and terminado; no environment activation, no prompt naming. |
| `termux-app` | ABSENT | `terminal-emulator/…` | One Android userland, no venv/activation concept; its relevance is the app-process seccomp answer, not a prompt. |
| `winlator` | ABSENT | `app/src/main/java/com/winlator/…` | proot + X, one image; no Python environments. |
| the shipped rootfs | PARTIAL | `usr/bin/python3.12` (musl), `/opt/gnu/python` (gnu) | Both interpreters exist; nothing activates a project's env for the terminal except `project-env.sh`'s `cd` hook. |

**Count:** 2 of 7 implement it, both by owning the terminal. A Space has one terminal visiting many
folders, which is why ADR-0195 chose the directory (`cd`) as the trigger; the gap is the user act
that the references do not have — sourcing the environment's own `activate`.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where activation lives | vscode-python/IntelliJ → the terminal's spawn; ours → the directory hook | Owning the terminal needs a per-folder restart; the hook follows `cd` | Keep the hook (ADR-0195), and make the venv's own `activate` enter the same mirror — the user act cannot be refused |
| How the gnu half reaches a process | env on the whole shell (contaminates `apk`) vs per-executable wrapper (ADR-0195) | A wrapper per name; the raw script stays raw | The wrapper, reached by rewriting the activation's PATH line at `sync` time |
| Prompt naming | venv's own `(.venv) ` vs the project mark `(<project>) ` | Two labels can coexist; the doubling cannot | Repair 3.12's double pair in the same activation block; leave the project mark as ADR-0195 has it |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference | Gap |
|---|---|---|---|
| Activation on entering a folder | `app/src/main/assets/space-tools/project-env.sh` | vscode-python `service.ts` | complete for `cd`, bypassed by `source` |
| Wrappers carrying the gnu half | `jupydroid-env.sh` `sync_environment` | ADR-0195 itself | present, but shadowed after `activate` |
| Prompt naming | `project-env.sh` `__jupydroid_project_mark` | IntelliJ's indicator | present; the venv's own rename doubles |
| `~/.ipython` | nothing | — | the interpreter creates it; `access` lies because `faccessat2` is not translated |

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — (no new type: a venv is a directory, ADR-0195) |
| `domain/port` | — |
| `data/<mechanism>` | `app/src/main/assets/space-tools/jupydroid-env.sh` (`sync_environment`, `enter_through_the_mirror`) |
| `data/fake` | — |
| `ui/<screen>` | — |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/JupydroidEnvSyncTest.kt`, `…/ProjectEnvHookTest.kt` |
| instrumented tests | — (the question is shell-and-env, answered by JVM tests and the tablet flow) |
| `.maestro/` flow + `scripts/` driver | `.maestro/ipython-in-activated-venv-part{1,2,3}-*.yaml`, `.maestro/fixtures/ipython-sigsys-probe.py`, `scripts/ipython-in-activated-venv-driver.sh` |

## Tasks

- [x] T1 — Measure and name: the refused syscall (`faccessat2`, arm64 439, `si_code` 1), the
      `.ipython` state, `activate`'s own lines, and the mirror/PATH order; red run of the demo driver
      on the tablet.
- [x] T2 — `jupydroid-env sync` makes the environment's own `activate` enter the mirror and name the
      environment once; idempotent; `deactivate` restores.
- [x] T3 — `~/.ipython` is writable from the terminal-started interpreter: the wrapper's
      `PROOT_SIGSYS_ENOSYS` answers `faccessat2` with ENOSYS and glibc falls back to `faccessat`.
- [x] T4 — The tablet demo green, and the item ships.

## Out of scope

- Running a glibc binary by absolute path from the terminal (`./.venv/bin/python`): ADR-0195's
  activation is by name, and by-path execution of a gnu interpreter stays the unsupported act it is
  today.
- Hand-made **musl** venvs: `jupydroid-env sync` refuses them by design (ADR-0166).
- The zsh startup ordering that hides the project mark until the first `cd` — a separate polish item
  if it is wanted.
