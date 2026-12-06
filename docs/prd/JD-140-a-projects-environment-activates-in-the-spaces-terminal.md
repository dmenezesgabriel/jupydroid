# JD-140 — A project's environment activates itself in the Space's terminal

Milestone: `M14` · State: in-progress · Depends on: JD-130 (`jupydroid-env`), the project-environment item · Closes: —

## Outcome

After `jupydroid-env create <project>`, `cd` into that folder (or any subfolder) and `pip`, `python`
and the environment's console scripts are that environment's, with the prompt naming it; `cd` out
and the Space's own Python is back.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | `cd` syncs the environment's wrappers before the prompt is redrawn; a slow disk delays the prompt a moment, and nothing is printed on success. |
| Empty (with actionable CTA) | A folder without a `.venv` (or with one whose `pyvenv.cfg` names the musl interpreter) changes nothing: the prompt and `python3` are the Space's. |
| Error (cause + recovery / retry) | A sync that fails activates nothing and leaves the script's own message on stderr, naming the environment and the shape it expected; the next `cd` retries. A hand-run `jupydroid-env sync <path>` refuses a non-gnu or malformed environment with the value and the expected shape. |
| Success | The prompt leads with `(<project>)`; `python`, `pip` and the environment's console scripts resolve inside its `bin` under the gnu env. |
| Persisted after kill & relaunch | The `.venv`, its wrappers and the project kernel are on the Space's disk; the next terminal's `cd` re-activates with no recreate. `JUPYDROID_PROJECT_ENV=0` in Space Settings survives a restart. |
| Layouts & accessibility | Terminal-only, on phone and tablet, light and dark: the mark is prompt text drawn at the terminal's own font size (checked at the tablet's 1.1). It adds no target, so no 48 dp rule applies; the terminal's canvas is not a screen-reader surface, and this item does not change that. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `JD-141`: the pip hint is suppressed inside an activated project, since bare `pip` there already installs for the kernel. |

## Demo

On **SM-X216B**, cold start:

1. Install, launch, open **Base (base)**, **New terminal**.
2. `jupydroid-env create hello`, then `cd hello` — the prompt reads `(hello)`.
3. `python -c 'import sys; print(sys.prefix)' > env-inside.txt` — the file reads
   `/home/jupydroid/hello/.venv`.
4. `pip install tabulate > pip.txt 2>&1; echo rc=$? >> pip.txt` — `rc=0`, and tabulate is under the
   environment's `site-packages`.
5. `cd ..` — the mark goes; `python3 -c 'import sys; print(sys.prefix)' > env-outside.txt` reads
   `/usr`, and `apk --version > apk.txt` still answers from the image.
6. Open `hello/imports.ipynb`, whose kernelspec is `hello-.venv`, and run
   `import tabulate; print(tabulate.__file__)` — it names the environment's site-packages.
7. Kill and relaunch: a new terminal, `cd hello`, the mark is back.
8. Set `JUPYDROID_PROJECT_ENV=0` under Space Settings → Environment variables, restart, `cd hello` —
   no mark, and `python3` is `/usr`.

Screenshots, UI dumps, `maestro.log` and `logcat` under `evidence/<flow-name>/` (local,
never committed). The frames are read, not only the dumps.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `vscode-python@f4c86e4f5f7c` | FULL | `src/client/terminals/activation.ts`, `src/client/terminals/envCollectionActivation/service.ts`, `indicatorPrompt.ts`, `deactivateService.ts`, `src/client/common/types.ts` | On terminal open, injects the selected interpreter's environment into the shell (`terminal.activateEnvironment`), marks the prompt with env variables where the shell can carry one, and offers deactivation; the environment is the workspace's selected interpreter, not the folder's. |
| `intellij-community@406a27a8da07` | FULL | `python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt`, `ShellExecOptionsCustomizer`, `sdk/Activatable` | Prepends the selected SDK's activation script to the shell through `JEDITERM_SOURCE` before it starts, with per-shell scripts. |
| `vscode-jupyter@f01d80ca0aa0` | PARTIAL | `src/standalone/intellisense/diagnosticsProvider.ts` (ADR-0192) | Does not activate terminals; moves installs into the kernel with `%pip`. |
| `vscode` (terminal shell integration) | PARTIAL | the shell-integration scripts | Provides the hook VS Code's Python extension uses; no Python semantics of its own. |
| `jupyterlab@7f0e690680a7` | ABSENT | `packages/services/src/terminal/manager.ts` (ADR-0192) | The terminal inherits the server's one environment; no per-folder activation. |
| `termux-app@3df69d1da197` | ABSENT | — | One toolchain in one prefix; nothing to switch between. |
| `winlator@fb66541b93a4` | ABSENT | — | Guest container, one environment. |
| the shipped rootfs | ABSENT | — | `jupydroid-env` creates and registers; no terminal hook. |

**Count:** 2 of 8 implement it, 2 partially. None switches on `cd`; the two that implement it pick
the environment once, at terminal creation, because a desktop terminal belongs to a project. A Space
holds every project in one workspace and one terminal outlives a folder, so the trigger has to be the
directory, not the terminal.

## Implementation inventory

### vscode-python@f4c86e4f5f7c

| Concern | Files |
|---|---|
| Domain model | `src/client/pythonEnvironments/info/index.ts` (`PythonEnvironment`), `src/client/interpreter/contracts.ts` |
| Port / protocol | `src/client/common/terminal/types.ts` (`ITerminalActivator`), `src/client/terminals/types.ts` |
| Adapter | `src/client/terminals/activation.ts`, `src/client/terminals/envCollectionActivation/service.ts`, `indicatorPrompt.ts`, `deactivateService.ts` |
| UI entry point | the VS Code terminal's `+`; the setting at `src/client/common/types.ts:189` |
| Persisted state | VS Code settings (`terminal.activateEnvironment`), the workspace's selected interpreter |
| Empty / error / loading states | no selected interpreter → no injection; shells whose prompt cannot be set reliably (PowerShell, fish) → a one-time notification instead |
| Accessibility specifics | none beyond the terminal's own |
| Edge cases it handles | hidden/strictEnv terminals are skipped; shell detection per platform |

### intellij-community@406a27a8da07

| Concern | Files |
|---|---|
| Domain model | `sdk/PythonEnvironment`, `sdk/Activatable` |
| Port / protocol | `ShellExecOptionsCustomizer` |
| Adapter | `python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt` |
| UI entry point | opening a terminal; the selected project SDK |
| Persisted state | the project SDK |
| Empty / error / loading states | no env → no injection; conda without `conda init` → an ask |
| Accessibility specifics | none |
| Edge cases it handles | per-shell activation scripts; paths with spaces via `JEDITERM_SOURCE_SINGLE_ARG` |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Trigger | vscode-python, intellij → at terminal open | Simple, but one Space's terminal visits many projects | A `cd` hook (ash function, zsh `chpwd`) — the directory is what changes. |
| What activation exports | references → `PATH` (and prompt vars) | ADR-0182 measured that PATH alone runs a gnu script under the musl env and kills it | A wrapper per executable in the environment's `bin`, each exec'ing it under the glibc half of the split (ADR-0166) — the wrappers are the activation. |
| Prompt | virtualenv/conda convention → `(name)` prefix; vscode-python → env-variable prompt where possible | A prefix is plain shell text and works in ash and zsh | The prefix, `(<project>) `, with the original prompt restored on exit. |
| Off switch | VS Code → a setting; IntelliJ → none | A new toggle is more UI for one boolean | The Space's existing environment-variable setting: `JUPYDROID_PROJECT_ENV=0`. |
| Non-interactive | all → hooks live in shell startup files | | `ENV` is read only by an interactive ash; zsh's drop-in runs only for interactive shells; a script or pipe never activates. |
| Refresh | vscode-python → static at open | Wrappers can go stale when the env's `bin` gains a script | Sync on entering the folder and after the env's own `pip` runs. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A project environment exists and is a kernel | `app/src/main/assets/space-tools/jupydroid-env.sh` | — | complete |
| gnu console scripts answer by name | `GnuConsoleScriptBridge.kt` for `pkgs-gnu/bin` | — | partial: registered environments are explicitly not bridged (ADR-0182) |
| Environment activation in a terminal | absent | `vscode-python@f4c86e4f5f7c src/client/terminals/envCollectionActivation/service.ts` | absent |
| A prompt mark | absent | `…/indicatorPrompt.ts` | absent |
| `cd` hook | absent | `intellij`/`vscode` supply shell integration, not a cd hook | absent |

## Deviations

- No `deactivate` command: leaving the folder is the deactivation, and `JUPYDROID_PROJECT_ENV=0` is
  the off switch. VS Code's explicit deactivate exists because its activation is not directory-bound.
- The wrapper carries the terminal's `PATH` (with the environment's `bin` first) rather than the
  kernelspec's fixed `PATH`; the glibc half (`LD_PRELOAD`, `PYTHONUSERBASE`, `PROOT_SIGSYS_ENOSYS`)
  is the spec's, byte for byte, so the two cannot disagree about the env that matters.
- zsh's hook is a drop-in at `/etc/zsh/zshrc.d/`, which Alpine's `zsh` sources for interactive
  shells; sh's is `ENV`. No shell's global rc is edited.

## Open decisions

Each was settled on evidence in this item; the durable answer is ADR-0195.

- Does busybox ash read `ENV` without a login shell, and can a function call `builtin cd`? Measured
  in the image's shell: `ENV` is sourced for an interactive `sh`, and `command cd` works inside a
  function.
- Does zsh offer a directory hook and a system drop-in? Measured with the image's `zsh 5.9`:
  `/etc/zsh/zshrc.d/*.zsh` are sourced for interactive shells and `chpwd` fires per `cd`.
- Can a wrapper reproduce the gnu half without the musl preload? ADR-0182 measured the failure; the
  wrapper shape is the same one its bridge writes.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `PythonEnvironment.kt` (read only), `SpaceVariables.kt` (the derived `ENV`) |
| `domain/port` | — |
| `data/<mechanism>` | `app/src/main/java/com/jupydroid/app/data/space/JupydroidProjectEnv.kt` (new), `AndroidSpaceStartInstall.kt`, `SpaceRuntime.kt` |
| `data/fake/` | — (no port) |
| `ui/<screen>` | — (the prompt is the shell's) |
| `di/AppContainer` | — |
| unit tests | `JupydroidProjectEnvTest`, `SpaceRuntimeTest`, `SpaceVariablesTest` |
| instrumented tests | none new: the terminal is a Canvas, and the JVM tests run the shell script while the demo drives the real terminal |
| `.maestro/` flow + `scripts/` driver | `project-environment-part1-create.yaml`, `part2-activate.yaml`, `part3-notebook.yaml`, `scripts/project-environment-driver.sh` |
| assets | `space-tools/project-env.sh`, `space-tools/project-env.zsh`; `space-tools/jupydroid-env.sh` gains `sync` |

## Tasks

- [x] T1 — `jupydroid-env sync <venv>` writes one `#!/bin/sh` wrapper per executable in the
  environment's `bin` under its own `.jupydroid/bin`, under the gnu half; red first on `JupydroidEnvSyncTest`.
- [x] T2 — the app installs `project-env.sh` and the zsh drop-in on every start and exports `ENV`;
  red first on `JupydroidProjectEnvTest` and `SpaceRuntimeTest`.
- [x] T3 — the hook activates on `cd`/`chpwd`, marks the prompt, restores on exit, honours
  `JUPYDROID_PROJECT_ENV=0`, and never loads non-interactively; red first on `ProjectEnvHookTest`.
- [x] T4 — the docs page and ADR-0195, which amends ADR-0182's registered-environments line.
- [x] T5 — the Maestro demo and the `cd` cost measurement on the tablet.

## Out of scope

- `deactivate` as a command; the setting and `cd` out cover it.
- Activating a **musl** environment: its interpreter already inherits the terminal's env, so bare
  `pip` in it works without a wrapper; the item is about the gnu environments `jupydroid-env create`
  makes.
- A separate environment per subfolder nested inside a project: the nearest ancestor with
  `.venv/pyvenv.cfg` wins, and nested projects are not detected.
- The pip hint (JD-141) and the cell's `ModuleNotFoundError` note, which are their own item.
