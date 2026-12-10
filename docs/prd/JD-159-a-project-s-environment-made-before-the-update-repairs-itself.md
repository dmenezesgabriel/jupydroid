# JD-159 — A project's environment made before the update repairs itself the first time it is entered

Milestone: `M13.5` · State: in-progress · Depends on: JD-155 · Closes: — (it completes
`GAP-246`'s repair for the environment that report was made on: JD-155 covers environments created
after it, this covers the ones created before)

## Outcome

A person whose project `.venv` was created by an APK that predates ADR-0215 opens a Space's
terminal, `cd`s into the project, and gets a working environment — `ipython` answers through the
wrapper mirror and the prompt names the environment once — with no explicit `jupydroid-env sync`.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | `cd` into the project is instant when nothing is stale; a first entry after the update runs one sync, whose only visible effect is the prompt appearing. |
| Empty (with actionable CTA) | A project with no `.venv`, or no mirror yet, is the existing path: the first `cd` syncs and activates (unchanged). |
| Error (cause + recovery / retry) | A sync that fails activates nothing, prints the helper's message, and the next `cd` retries (unchanged, `ProjectEnvHookTest.aFailedSync_activatesNothingAndTheNextCdRetries`). |
| Success | `command -v ipython` is `.venv/.jupydroid/bin/ipython`, `ipython -c 'print(6*7)'` prints `42` and exits 0, and the prompt reads `(.venv) (test-123)`. |
| Persisted after kill & relaunch | The repaired `activate` is a file: after a kill and relaunch, `cd` re-activates with no sync and the same results. |
| Layouts & accessibility | No new screen, control or label; the outcome is text in the terminal. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

On the arm64 tablet (`SM-X216B`), because the environment's interpreter is the gnu payload and
only arm64 ships a rootfs ([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)):

1. Install the **pre-fix** build (`5487bb0ce^`, ADR-0215's parent — the published v0.12.1's
   behaviour). In base's terminal: `jupydroid-env create test-123`, then
   `~/test-123/.venv/bin/pip install ipython` and `jupydroid-env sync ~/test-123/.venv`. Record
   the old state: `grep -c jupydroid-env ~/test-123/.venv/bin/activate` is `0`, and
   `.jupydroid/bin` is newer than `.venv/bin`.
2. Install this tree's build **before** this item's fix (HEAD at the time of the run) over it —
   `adb install -r` keeps `files/`, so the environment survives. Open a terminal and `cd
   test-123`: `ipython -c 'print(6*7)'` dies of the refused system call and the prompt reads
   `((.venv) )`. **Red**, with a screenshot and a dump of that moment.
3. Install this tree's build **with** the fix. Open a terminal, `cd test-123` — no `jupydroid-env
   sync` typed: `ipython -c 'print(6*7)'` prints `42` and exits 0, and the prompt reads
   `(.venv) (test-123)`. Screenshot and dump at the `cd` and at the `42`.
4. Kill and relaunch the app, open a terminal, `cd test-123`: the same `42` and the same prompt,
   and no sync runs (`grep` of the shell history has no `sync`), proving the repair is in the
   file, not in memory.

Screenshots, dumps and `maestro.log` stay in `evidence/<flow>/`, local and gitignored
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)); the commit
body records what each step showed.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | A terminal is xterm.js; no environment activation exists in the package tree. |
| `vscode` | PARTIAL | `src/vs/platform/terminal/common/terminal.ts` | The terminal is xterm.js; activation is an extension's job. |
| `vscode-jupyter` | ABSENT | `package.json` | Creates and selects environments; activates nothing in a terminal. |
| `intellij-community` | ABSENT | `python/` (grep for `VIRTUAL_ENV`) | No terminal activation in the cloned tree; PyCharm's own is not vendored here. |
| `termux-app` | ABSENT | — | No notion of a Python environment. |
| `winlator` | ABSENT | — | No shell environment management. |
| the shipped rootfs | PARTIAL | `usr/lib/python3.12/venv/scripts/common/activate` | CPython's raw `activate`; nothing in it can tell that a newer client wants it rewritten. |

**Count:** 0 of 7 states the rule this item implements, and 2 of 7 (vscode, the rootfs) own a half
of it. The absence is the point: the reference hosts do not have a *persisted* activation file that
a client update must migrate, because they activate per terminal from the client
(`vscode-python` `src/client/terminals/envCollectionActivation/service.ts`
feeds the environment to every new terminal through VS Code's environment-variable collection).
Our activation is a file in the user's environment, so the client that wrote it can be older than
the client that reads it — the state this item repairs.

## Implementation inventory

### `vscode-python@5ec1d1b4`

| Concern | Files |
|---|---|
| Domain model | `src/client/pythonEnvironments/info/index.ts` |
| Port / protocol | `src/client/terminals/types.ts` (`ITerminalEnvVarCollectionService`) |
| Adapter | `src/client/terminals/envCollectionActivation/service.ts` |
| UI entry point | `src/client/terminals/activation.ts` |
| Persisted state | none — the environment is recomputed per terminal |
| Empty / error / loading states | `service.ts`'s prompt choice and `deactivate` |
| Accessibility specifics | — |
| Edge cases it handles | shells whose prompt cannot be set from variables (`noPromptVariableShells`) |

**Where the two approaches disagree:** vscode never persists an activation, so it cannot be stale;
we persist one so that `source …/activate` works without the app in the loop (ADR-0215). That
choice is what makes a migration necessary, and it is the one this item keeps.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Who decides a sync is needed | `vscode-python` → the client recomputes per terminal; ours today → the `cd` hook's two timestamps | A persisted file can be older than the reader, which is exactly this defect | The helper owns the rule (`needs-sync`) and the hook asks: one home for "stale", and the activation's own rewrite is part of it |
| Cost of asking | ask on every `cd` vs only on entry | A `cd` inside one project must stay free; an entry is rare | Ask on entry only — `__jupydroid_project_refresh` already returns early for the environment it is in |
| Where the marker lives | duplicate the marker in the hook vs a helper verb | A duplicated literal is a second home for one fact | The helper answers; the hook names no marker |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Rewrite the activation | `app/src/main/assets/space-tools/jupydroid-env.sh` (`enter_through_the_mirror`, called before the freshness return in `sync_environment`) | — | Complete for an explicit sync |
| Decide when to sync | `app/src/main/assets/space-tools/project-env.sh:50` — mirror missing or `bin` newer than the mirror | `vscode-python@5ec1d1b4` recomputes | **Partial**: an environment whose mirror is newer than `bin` and whose activation is raw is never re-synced |
| Tell "rewritten" from "not yet" | `ACTIVATION_MARKER` in the helper only | — | Absent from the hook's decision |

Ours is **present but partial**: the repair exists, its trigger does not see the state the report
is in.

## Deviations

- No new asset and no sourced shared file: the helper already owns the marker, so the hook asks it
  rather than repeating the marker's text. One process on entry, none on a `cd` that stays.
- The hook keeps activating the environment when the helper cannot answer (a missing or broken
  helper): a mirror that is there still works, and only a *failed sync* leaves the shell
  unactivated, as today.

## Open decisions

None: the state to detect is named by ADR-0215's own file (the marker it appends), and the cost of
asking is one short-lived process per project entry.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | `app/src/main/assets/space-tools/jupydroid-env.sh` (the rule and the verb), `app/src/main/assets/space-tools/project-env.sh` (the hook asks) |
| `data/fake` | `ProjectEnvHookTest`'s `FakeJupydroidEnv` (answers the verb) |
| `ui/<screen>` | — (terminal text only) |
| `di/AppContainer` | — (`JupydroidEnvHelper.install` already writes both assets) |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/JupydroidEnvSyncTest.kt`, `ProjectEnvHookTest.kt` |
| instrumented tests | — |
| `.maestro/` flow + `scripts/` driver | `scripts/environment-repairs-after-update-driver.sh` + `.maestro/environment-repairs-after-update-*.yaml` |

Every port gets a `Fake…` in `data/fake/`: no port changes here.

## Tasks

- [ ] T1 — `jupydroid-env needs-sync <environment>`: 0 when the mirror is missing or older than
  `bin`, or the activation does not carry the rewrite; 1 otherwise. Red: the verb does not exist.
- [ ] T2 — the `cd` hook asks the helper instead of testing timestamps, so an entry into an
  environment made before the rewrite repairs it. Red: `ProjectEnvHookTest`'s old-environment case.
- [ ] T3 — the tablet demo above, with the pre-fix build, HEAD and the fix, kill and relaunch.

## Out of scope

- The one-time cost of the first sync in a large environment: owned by `JD-146`'s extraction work.
- Environment *creation* and kernel registration: `JD-130`/`JD-155`.
- Repairing a *musl* environment: it is refused by design (ADR-0166).
