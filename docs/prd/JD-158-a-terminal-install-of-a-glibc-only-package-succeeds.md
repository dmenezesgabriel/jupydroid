# JD-158 — A terminal install of a glibc-only package succeeds for the notebook's kernel

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: GAP-247

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

`pip install streamlit` in a Space's terminal finishes with `Successfully installed` instead of
backtracking to streamlit 0.8.2 and ending in `ResolutionImpossible`, and the next cell's
`import streamlit` answers — because an install the terminal's interpreter cannot resolve is
completed for the notebook's kernel, the interpreter that can.

## Measured before coding

Two readings, quoted from where they were taken. The tablet readings are T2's; the rest were read
on the host on 2026-12-10.

**The terminal's pip is refused the source distributions by the app.** `SpaceRuntime.environment`
(`app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt`) exports
`PIP_ONLY_BINARY=:all:`, `PIP_BREAK_SYSTEM_PACKAGES=1` and `PYTHONUSERBASE=/pkgs` to every Space
process, and `SpacePipConfig` adds `user = true` in `usr/pip.conf`. So a release with no wheel for
cp312 musllinux aarch64 is simply not a candidate.

**One dependency of streamlit has no musllinux release at all.**
`python3 scripts/read_wheel_platforms.py --family musllinux --arch aarch64 <package>`, over the 18
base dependencies streamlit 1.68.0 declares (`Requires-Dist`, PyPI, 2026-12-10):

| Package | musl (cp312, aarch64) | manylinux (cp312, aarch64) |
|---|---|---|
| `watchdog` | **0 of 57 releases**; 7.1.1 ships `py3-none-manylinux*` wheels only | 3 of 57, from 2.1.5 |
| `altair`, `click`, `packaging`, `requests`, `typing-extensions`, `anyio`, `pydeck`, `protobuf`, `starlette`, `uvicorn`, `python-multipart`, `websockets`, `itsdangerous` | a `py3-none-any` wheel | the same wheel |
| `numpy`, `pandas`, `pillow`, `pyarrow`, `tornado` | a `musllinux_*_aarch64` wheel | a `manylinux_*_aarch64` wheel |

`watchdog` is a non-Darwin dependency (`platform_system != "Darwin"`) of every streamlit since the
line that requires it, and pip cannot satisfy it for musl at any version under `:all:`. It then
backtracks: streamlit 0.16.2–0.8.2 avoid `watchdog` but need `futures`, `enum-compat`,
`tensorflow`, `aiohttp==3.2.1` or a 4.x `tornado` — none of which has a cp312 wheel either, which is
why the report's error named `tornado` and `futures` too. The kernel's gnu target satisfies all 18
packages.

**What that settles.** No streamlit version can install for the terminal's musl interpreter, so the
capability cannot be a wheel, an index setting or a resolver flag: it exists only on the kernel's
interpreter, which a cell already expects ([ADR-0166](../adr/0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md),
[ADR-0192](../adr/0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)).

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | pip's own progress, unchanged: the failed attempt prints its output as it happens, then the kernel's install prints its own |
| Empty (with actionable CTA) | `—`: no list or panel is involved |
| Error (cause + recovery / retry) | A command the kernel's interpreter also cannot satisfy (a typo, an unreachable index) prints pip's own error twice and returns the second run's exit code; nothing is installed in either user base |
| Success | `pip install <glibc-only package>` prints pip's failure for the terminal, then one line saying it is installing for the notebook's kernel, then the kernel's `Successfully installed`; `import` in the next cell answers |
| Persisted after kill & relaunch | The install is in `/pkgs-gnu` on the Space's disk; a relaunch's first cell imports it with no further command |
| Layouts & accessibility | Two lines of plain text on stderr, in the terminal, at the shipped font scales; no new control, no new layout |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Tablet only (`SM-X216B`): the terminal and the kernel exist only under the arm64 rootfs, and on
x86_64 `MainActivity` falls back to `FakeKernelGateway`
([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. Cold start; install the debug build; launch; open `base`; tap **Run**; open the terminal (the
   rail's terminal icon).
2. Read the configuration the report's failure depends on: `pip config debug`,
   `python3 -c 'import sys, sysconfig; print(sys.executable, sysconfig.get_platform())'`, and
   `env | grep -E 'PIP_|PYTHONUSERBASE'`. The first names the config files, the second says
   `linux-aarch64`/musl, the third `PIP_ONLY_BINARY=:all:`.
3. **Red**: `pip install streamlit` ends in `ERROR: ResolutionImpossible` naming `watchdog`'s
   neighbours, and a cell's `import streamlit` says `ModuleNotFoundError`.
4. **Green**: the same command now prints pip's failure, `That could not be installed into the
   terminal's Python.`, `Installing it for the notebook's kernel instead.`, and ends
   `Successfully installed streamlit-…`. A cell's `import streamlit; print(streamlit.__version__)`
   prints the version, and `sys.executable` in that cell is `/opt/gnu/python/bin/python3.12`.
5. The symmetric half: `pip uninstall streamlit` in the terminal removes it from the kernel (its
   musl base never had it), and the cell's import fails again.
6. Unchanged: `pip install tabulate` still lands in the terminal's Python, prints the existing
   `Run: jupydroid-env pip install tabulate` notice, and a cell cannot import it.
7. Kill and relaunch; **Run**; a cell imports a package installed in step 4 again (after
   reinstalling it), so the install lives on disk and not in one session.

Screenshots **and a UI dump at each step that changes the screen**, plus `maestro.log` and the
terminal's captured output, go under `evidence/<flow-name>/` (local, never committed,
[ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

Verified by reading the code at the pinned SHAs of [`../README.md`](../README.md); the reference trees
are `reference/research_repos/`.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | PARTIAL | `packages/services/src/terminal/manager.ts`, `packages/services/src/terminal/restapi.ts` | The terminal is started by the server (`POST terminals`), so its process is the server's environment, and the default kernel *is* that interpreter: no second Python to cross |
| `vscode-python` | PARTIAL | `src/client/terminals/activation.ts` | The selected SDK's activation is injected into every new terminal; one interpreter, chosen before the shell starts. Declined here: the terminal's `python3` must stay musl for `apk`, `SHELL` and `python3 -m venv` ([ADR-0182](../adr/0182-gnu-console-scripts-are-answered-by-live-synced-wrappers-not-by-path.md)) |
| `vscode-jupyter` | PARTIAL | `src/standalone/intellisense/diagnosticsProvider.ts` | Moves `!pip` into the kernel as `%pip` and offers it as a Quick Fix — an edit of the cell, not a terminal install |
| `intellij-community` | PARTIAL | `python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt` | Activates the SDK's virtualenv in the terminal; one interpreter |
| `termux-app` | ABSENT | — | A terminal and a package manager for the host userland; nothing crosses interpreters |
| `winlator` | ABSENT | — | A Wine container; no Python install path |
| the shipped rootfs | FULL (the problem) | `tools/rootfs/Dockerfile`, `app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt` | Two interpreters by design (ADR-0166); the terminal's pip installs for musl and cells import from gnu |

**Count:** 0 of 7 retries a failed install for another interpreter. The four Python products avoid
the question by never having two live interpreters; the Space cannot copy that, so it answers the
question they do not have.

## Implementation inventory

Reference trees are read-only; the files below are the ones that answer "which interpreter does a
terminal install use".

### `jupyterlab` (`jupyterlab@7f0e690680a7`)

| Concern | Files |
|---|---|
| Terminal environment | `packages/services/src/terminal/manager.ts`, `packages/services/src/terminal/restapi.ts` (`startNew` posts to the server, which spawns the process) |
| Kernel/terminal relation | `packages/services/src/kernel/default.ts` (the kernel is the same server's interpreter) |

### `vscode-python` (`vscode-python@f4c86e4f5f7c`)

| Concern | Files |
|---|---|
| Activation into a terminal | `src/client/terminals/activation.ts`, `src/client/terminals/envCollectionActivation/` |
| Interpreter selection | `src/client/interpreter/configuration/interpreterSelector/interpreterSelector.ts` |

### `vscode-jupyter` (`vscode-jupyter@f01d80ca0aa0`)

| Concern | Files |
|---|---|
| `!pip` diagnostics and the Quick Fix | `src/standalone/intellisense/diagnosticsProvider.ts` |

### `intellij-community` (`406a27a8da07`)

| Concern | Files |
|---|---|
| Terminal activation | `python/terminal/backend/src/com/intellij/python/terminal/PyVirtualEnvTerminalCustomizer.kt` |

**Where they disagree:** VS Code and IntelliJ activate an interpreter *before* the shell exists;
JupyterLab lets the terminal be the server's interpreter; vscode-jupyter edits the cell instead. The
Space can do none of the first three (its shell must stay musl), and the cell is not where the
complaint happens, so the remaining option is to complete a failed terminal install where the cell
reads it.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| What "install" means in a two-interpreter Space | jupyterlab → one interpreter; vscode → activate before the shell; us → bare pip stays musl (ADR-0192) | Activating is impossible here; repointing bare pip breaks ADR-0011's measured contract and the shipped `pip install uv` flow | Keep every *successful* install's meaning, and complete only the one pip could not do for the terminal |
| How a platform-incompatible install is noticed | pip's message (`ResolutionImpossible`) vs its exit status | Parsing text means capturing stderr, which changes pip's colour and the pass-through ADR-0196 promises | The exit status: a failed install installed nothing, so re-running the same arguments for the kernel is safe and cannot loop |
| What the person is told | silence / a two-line notice / the command to retype | Silence hides where the package went; retyping is the guidance the item is meant to replace | Two lines on stderr, in the existing notice's voice, before the kernel's output |
| The reverse verb | leave `uninstall` alone vs complete a no-op uninstall for the kernel | Leaving it strands a package the retry installed in a base bare pip cannot remove | Complete it: a no-op uninstall (the terminal's site unchanged) runs for the kernel too |
| The switch | a new variable vs reuse `JUPYDROID_PIP_HINT` | A new variable is a second thing to learn | Reuse it: one switch turns off everything bare `pip` adds |

Anything here that outlives the item becomes an ADR before the PRD is deleted: ADR-0220.

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A terminal install for the kernel | `app/src/main/assets/space-tools/pip-hint.sh` (the notice) and `space-tools/jupydroid-env.sh` (`pip` verb) | none | present and partial: the person must retype the command the notice prints, and after a failure nothing is printed |
| Knowing which pip answered | `pip-hint.sh` (`That installed into the terminal's Python…`) | `intellij-community@406a27a8da07 …/PyVirtualEnvTerminalCustomizer.kt` (activation instead) | complete for a successful install |
| Explaining a package no target has | `PipInstallExplanation` (`ui/editor/PipInstallExplanation.kt`, ADR-0165) | `vscode-jupyter@f01d80ca0aa0 …/diagnosticsProvider.ts` | present for cells only; a terminal has no such reading, and this item does not add one |
| Counting what a target can install | `scripts/read_wheel_platforms.py` | — | complete (a measurement, not a gate) |

Ours is **present and partial**: two routes exist (`jupydroid-env pip`, the notice) and the third —
the one the report hit — is a failed command with no way forward.

## Deviations

- The retry runs for any failed install, not only for a missing-wheel one: pip gives no
  machine-readable reason, and the alternative is capturing pip's stderr, which the notice's
  contract forbids. A failure the kernel shares costs one extra resolve and prints the same error.
- A hand-made virtualenv put on `PATH` without `VIRTUAL_ENV` is indistinguishable from the image's
  pip, so a failed install there is also completed for the kernel; the line says so, and sourcing
  the venv's `activate` (the documented route) sets `VIRTUAL_ENV` and turns it off.
- Only the interactive shell's `pip` changes. `python3 -m pip`, a script's `pip` and a redirected
  stdout keep today's behaviour, as ADR-0196 already decided for the notice.

## Open decisions

None left to take before coding. Decided on the evidence above and recorded in ADR-0220:

1. The install is completed through `jupydroid-env pip`, not by repointing bare pip or allowing
   source distributions.
2. The trigger is pip's exit status (install) or an unchanged user base (uninstall), never pip's
   message.
3. `JUPYDROID_PIP_HINT=0` turns the retry off with the notice.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — (the behaviour lives in the Space's shell asset, as ADR-0196's notice does) |
| `data/fake` | — |
| `ui/<screen>` | — (terminal text only) |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/PipHintShellTest.kt` |
| instrumented tests | — (the question is not "is there something to press"; the device reading is T2's and the demo's) |
| `.maestro/` flow + `scripts/` driver | `.maestro/pip-install-glibc-only-*.yaml`, `scripts/pip-install-glibc-only-driver.sh` |
| the behaviour | `app/src/main/assets/space-tools/pip-hint.sh` |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [ ] T1 — Write this PRD (`docs(prd)`).
- [ ] T2 — Reproduce on the tablet and record the configuration: `pip config debug`, the
  interpreter and platform, `PIP_ONLY_BINARY`, the failing `pip install streamlit` and the cell's
  `ModuleNotFoundError` (red), into `evidence/<flow-name>/` (`test(terminal)`).
- [ ] T3 — Red test then green: a failed `pip install` is completed for the kernel, prints the two
  lines, and returns the kernel run's status (`test(terminal)`, `fix(terminal)`).
- [ ] T4 — Red test then green: a `pip uninstall` that changed nothing in the terminal's base is
  completed for the kernel (`test(terminal)`, `fix(terminal)`).
- [ ] T5 — Red tests then green: the gates — a successful install, a query, a redirected stdout, a
  venv, a project environment, a musl default kernel and `JUPYDROID_PIP_HINT=0` (`test(terminal)`).
- [x] T6 — ADR-0220, the docs-site's "Installing from the terminal", and the asset's header comment
  (`docs(terminal)`).
- [ ] T7 — The driver and flows, the tablet demo, the frames looked at, GAP-247's repaired text and
  the backlog row (`test(terminal)`), with `Order-Done: 46` in the body.

## Out of scope

- Making a `musllinux` target install a package that has only `manylinux` wheels, or building one
  from source on device: the libc split is deliberate (ADR-0166).
- A per-package explanation of why the terminal's pip failed (`PipInstallExplanation`, ADR-0165,
  answers that inside a cell).
- Turning off `PIP_ONLY_BINARY` for the terminal: an install into `/pkgs` is one a cell cannot
  import, which is the complaint this closes.
