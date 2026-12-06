# JD-141 — A bare `pip install` in a Space's terminal says which Python took it

Milestone: `M14` · State: in-progress · Depends on: JD-130 (`jupydroid-env pip`), JD-140 (the terminal hook) · Closes: —

## Outcome

A person who types `pip install tabulate` in a Space's terminal reads pip's own answer and then one
calm line telling them the package went to the terminal's Python, with the exact command that
installs for the notebook's kernel and their own arguments in it.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The hint is printed after pip finishes; pip's own progress and output are live and unchanged. |
| Empty (with actionable CTA) | `pip --version`, `list`, `show`, `help` and `download` print nothing extra: there is no install to redirect. |
| Error (cause + recovery / retry) | pip's error and exit code pass through untouched; the hint still names the kernel's command after a failed install if the user base changed, because the next attempt will need it. A terminal whose stdout is a pipe or a file prints nothing extra. |
| Success | Two lines on stderr after pip's own output: `pip installed into the terminal's Python, not the notebook's kernel.` and `Run: jupydroid-env pip install tabulate`. No banner, no box, no exclamation mark. |
| Persisted after kill & relaunch | The hook is reinstalled on every Space start; `JUPYDROID_PIP_HINT=0` in Space Settings survives a restart. |
| Layouts & accessibility | Terminal-only; the hint is text at the terminal's font size (checked at the tablet's 1.1), read as ordinary output by a screen reader reading the terminal's text. No target. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | The cell's `ModuleNotFoundError` note is **T2**, scoped here with its own evidence, never merged into T1. |

## Demo

On **SM-X216B**, cold start, in Base's terminal at font_scale 1.1:

1. `pip install tabulate` — pip's output, then the two-line hint naming
   `jupydroid-env pip install tabulate`.
2. `pip install tabulate` again — `Requirement already satisfied`, and **no** hint.
3. `pip --version`, `pip list`, `pip show tabulate`, `pip help`, `pip download tabulate` — no hint.
4. `jupydroid-env pip install tabulate` — no hint.
5. `pip install tabulate > pip.txt 2>&1` — no hint in the file or on screen (stdout is not a tty).
6. `cd hello` (a project activated by JD-140), `pip install tabulate` — no hint: bare pip there is
   the kernel's.
7. Set `JUPYDROID_PIP_HINT=0` under Space Settings → Environment variables, restart, `pip install
   six` — no hint.
8. `python3 -m pip install six` — no hint: the hook wraps `pip`, not the module.

Screenshots, UI dumps, `maestro.log` and `logcat` under `evidence/<flow-name>/` (local, never
committed). The frames are read, not only the dumps.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `vscode-jupyter@f01d80ca0aa0` | PARTIAL | `src/standalone/intellisense/diagnosticsProvider.ts` (ADR-0192) | Moves `!pip` into the kernel with `%pip` as a Quick Fix; no notice after a terminal install. |
| `vscode-python@f4c86e4f5f7c` | ABSENT | `src/client/terminals/envCollectionActivation/service.ts` | Activates the selected interpreter in the terminal, so the wrong-environment install does not arise. |
| `intellij-community@406a27a8da07` | ABSENT | `PyVirtualEnvTerminalCustomizer.kt` | Activates the project SDK before the shell starts; no post-install notice. |
| `jupyterlab@7f0e690680a7` | ABSENT | `packages/services/src/terminal/manager.ts` | Terminal inherits the server env; no notice. |
| `conda` | PARTIAL | `conda/shell/etc/profile.d/conda.sh` | A shell hook prints the active environment in the prompt and a `conda init` notice, not a per-install redirect. |
| `pyenv` | PARTIAL | `libexec/pyenv-init` | A shim in front of every command prints a version notice when the shim has no version; not a pip-specific redirect. |
| `termux-app@3df69d1da197` | ABSENT | — | One toolchain. |
| `winlator@fb66541b93a4` | ABSENT | — | One environment. |

**Count:** 0 of 8 implements a post-install wrong-interpreter notice; 3 are partial and solve the
same complaint by activating the right environment instead. Nothing to copy verbatim.

## Implementation inventory

### vscode-jupyter@f01d80ca0aa0

| Concern | Files |
|---|---|
| Domain model | `src/standalone/intellisense/types.ts` (diagnostic) |
| Port / protocol | LSP diagnostics publishing |
| Adapter | `diagnosticsProvider.ts` |
| UI entry point | the squiggle and Quick Fix on `!pip` |
| Persisted state | none |
| Empty / error / loading states | nothing when the line is `%pip` already |
| Accessibility specifics | the diagnostics surface's own |
| Edge cases it handles | `!pip` variants and per-kernel interpreter |

### conda

| Concern | Files |
|---|---|
| Domain model | the active environment in `CONDA_PREFIX` |
| Port / protocol | shell hooks per shell |
| Adapter | `shell/etc/profile.d/conda.sh` |
| UI entry point | the prompt's `(env)` and `conda init` |
| Persisted state | `conda init` writes into the shell's rc |
| Empty / error / loading states | no active env → no prompt mark |
| Edge cases | shell detection, PowerShell policy |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Mechanism | vscode-python/intellij → activate the env; pyenv → a PATH shim | Activation is JD-140's answer and does not help a bare `pip` outside a project; a PATH shim must beat `/pkgs/bin`, which is the user base itself | An interactive-shell `pip` function, defined by the same hook JD-140 ships; scripts and `python3 -m pip` never see it. |
| Detect "changed something" | pip's stdout, a `--report` file, the site's mtime | Intercepting stdout would break pip's colouring and progress; `--report` does not exist for uninstall | The user base's `site-packages` directory mtime: two `stat`s around an install or uninstall. |
| Which kernel's command | resolve the spec at each pip run | A `jupyter kernelspec list` fork per pip run is slow | The app exports `JUPYDROID_DEFAULT_KERNEL_IS_GNU` once per Space, from the same spec the server starts. |
| Off switch | a new setting or an env var | A toggle is more UI for one boolean | `JUPYDROID_PIP_HINT=0` through the existing Environment variables setting. |
| Wording | conda's `(env)` mark, pyenv's version notice | Both imply a state change that did not happen | Two lines naming what happened and the command; the product's voice. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The kernel install verb | `app/src/main/assets/space-tools/jupydroid-env.sh` (`pip`) | — | complete |
| An interactive shell hook | `space-tools/project-env.sh` (JD-140) | conda's profile hook | present, extends to `pip` |
| A wrong-interpreter notice | absent | none | absent |
| Knowing the default kernel's libc | `SpaceRuntime` resolves the name, not the libc | — | absent |

## Deviations

- The hint is a shell function, not a pip plugin: pip has no post-install hook that does not
  restate its arguments, and a `sitecustomize` would load in every Python process, including the
  scripts the item must not change.
- The hint goes to stderr after pip finishes, never interleaved, so a redirected stdout is byte-for-byte
  pip's.

## Open decisions

Settled on evidence in this item; the durable answer is ADR-0196.

- A PATH wrapper loses to `/pkgs/bin` (`SpaceRuntime.environment`'s PATH lists it first) and
  writing into the user base would be a file pip owns; measured from the code.
- `[ -t 1 ]` is true for the terminal and false for the shipped `pip install uv >uv-pip.txt` flow
  and for a pipe.
- The site-packages directory's mtime changes when an install or uninstall adds or removes entries
  (measured on the tablet in the demo).

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `SpaceVariables.kt` (the new derived flag) |
| `domain/port` | — |
| `data/<mechanism>` | `SpaceRuntime.kt` (`JUPYDROID_DEFAULT_KERNEL_IS_GNU`), `JupydroidProjectEnv.kt` (installs the hint file) |
| `data/fake/` | — |
| `ui/<screen>` | T2 only: the cell's error rendering |
| `di/AppContainer` | — |
| unit tests | `SpaceRuntimeTest`, a shell test for the function |
| instrumented tests | none new; the terminal is a Canvas |
| `.maestro/` flow + `scripts/` driver | `pip-hint-part1-notice.yaml`, `part2-conditions.yaml`, `scripts/pip-hint-driver.sh` |
| assets | `space-tools/pip-hint.sh`; `space-tools/project-env.sh` sources it |

## Tasks

- [ ] T1 — the terminal's notice: `pip` as an interactive-shell function that passes through and
  prints the two lines when an install/uninstall changed the user base and the conditions hold; red
  first on a shell test and the device flow.
- [ ] T2 — the cell's note: a `ModuleNotFoundError` whose module is in the terminal's `/pkgs` but
  not in the kernel's `/pkgs-gnu` gets one line naming `%pip install <name>`; its own red test, its
  own demo, a separate commit.
- [ ] T3 — the docs page and ADR-0196.

## Out of scope

- Intercepting `python3 -m pip`, `uv pip` or a project environment's own pip; they are not the
  complaint and must keep their exact behaviour.
- Changing bare `pip`'s target (ADR-0192 forbids it) or the shipped `pip install uv` flow.
- A UI notice in the notebook for a terminal install; T2 is about a cell's own import error.
