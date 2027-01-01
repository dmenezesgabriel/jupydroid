# OPS-034 — The flows OPS-027's scoped suite found red are repaired

Milestone: `M13.5` · State: in-progress · Depends on: OPS-027 (shipped) · Closes: —

> An OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)): it
> repairs the repository's device flows and their harness; it ships no app capability of its own.
> This PRD is deleted when the item ships
> ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

Every one of the 48 flows that OPS-027's scoped suite found red on both this tree and `origin/main`
runs green on the tablet, each through its driver, without touching OPS-027's refactors — and a
build installed without executable native libraries fails as an unmet precondition rather than as
18 app-flow failures.

## The 48 reds, by first failing assertion

The first failing assertion of each flow, as recorded when OPS-027 filed the item:

| Group | Flows and first assertion |
|---|---|
| `Stop Base (base)` in the shared `open-base-space.yaml` (18) | `rotation-demo`, `run-dir-empty`, `save-all-demo`, `save-all-open-tabs`, `save-as-demo`, `save-as-new-name`, `save-conflict-demo`, `save-on-demand-demo`, `save-on-demand-icon`, `session-follows-rename-demo`, `tab-close-siblings-demo`, `tab-close-siblings-dirty`, `tab-delete`, `tab-menu-demo`, `tab-reload-demo`, `tab-reload-icon`, `terminal-input-verbatim`, `text-output-link-demo` — `Assert that "Stop Base \(base\)" is visible... FAILED` |
| `Save tab: notes.py` control (5) | `checkpoint-demo`, `checkpoint-follows-file`, `checkpoint-revert` — `Tap on "Save tab: notes.py"... FAILED`; `document-follows-file-demo`, `document-follows-file-no-reload` — `Assert that "Save tab: notes.py", enabled is visible... FAILED` |
| Older-build APK fixture (3) | `environment-repairs-after-update` — `the old-build APK is absent: the environment's old build`; `rootfs-advisories-demo`, `rootfs-alpine-3-23-demo` — `base's stamp already reads 32: install an older build first` |
| Git panel branch text (2) | `git-panel-branch`, `git-panel-demo` — `Assert that "master" is visible... FAILED` |
| `Back to files` label (2) | `new-python-file` — `Assert that "Back to files" is visible... FAILED`; `recents-records-what-was-opened` — `Tap on "Back to files"... FAILED` |
| Server/rootfs assertions (3) | `docker-demo` — `FAIL: the web framework did not answer`; `jd107-web-frameworks` — `FAIL: gradio app.py never announced its bind`; `language-server` — `FAIL: StdioLanguageServerDeviceTest did not pass` |
| Individual flows (15) | `cell-frame-wraps-its-numbers` (`ValueError: expected a band of ink for the numbers and one for the code`); `debugger-step-continue` (`Assert that "\[\*\]:" is visible... FAILED`); `delete-stops-session-demo` (`Tap on "Close tab: b.ipynb"... FAILED`); `diagnostic-detail` (`Assert that "Diagnostic detail" is visible... FAILED`); `leave-a-space` (`Tap on "Spaces"... timed out`); `list-selection` (`LookupError: 2 nodes have checked='true'; expected exactly one`); `not-text-demo` (`timed out: files/spaces/base/home/jupydroid/notes.txt never contained 'still'`); `opencode-narrow-screens` (`statistics.StatisticsError: no median for empty data`); `per-space-runtime` (`rm: files/spaces/space-1: Directory not empty`); `pip-uninstall-prompt` (`Tap on id: terminal-input... timed out`); `project-environment` (`Tap on "Settings Base \(base\)"... timed out`); `recreated-path-demo` (`Long press on "Tab: a.py"... FAILED`); `renamed-tab-demo` (`Assert that "Open tab: ${MAESTRO_RENAMED_FILE_STEM}.py" is visible... FAILED`); `rendered-link-demo` (`Assert that "Kernel actions" is visible... FAILED`); `tab-middle-press` (`asked for a 320dp window, the device reads 1280dp`) |

### The shared `Stop Base (base)` cause

The 18 flows did not fail in their own assertions. Their shared entry flow
`.maestro/open-base-space.yaml` waits for `Stop Base \(base\)` after tapping `Run Base \(base\)`,
and the app never reached the running state: the logcat of those runs records
`server.preread.failed` and `java.io.IOException: Cannot run program
"/data/app/.../lib/arm64/libproot.so": error=2, No such file or directory`. The locally built
`app/build/outputs/apk/debug/app-debug.apk` contains `lib/arm64-v8a/libproot.so`, and
`app/build.gradle.kts` sets `useLegacyPackaging = true`, so the build the flows ran against was
installed without its executable native libraries.

`scripts/maestro-run.sh`'s `require_installed_app` checks only that the package is listed. It
cannot tell an installed build with its native libraries from one without, so the failure surfaced
inside the first flow that starts a Space. T1 turns that into an unmet precondition and puts the
current debug build on the tablet, then re-runs the 18 drivers before any of them is called
repaired.

## Demo

This is an OPS item: it ships no app screen of its own, and its evidence is each repaired driver's
own device run. Every flow runs on the tablet `AGENTS.md` rule 2 names (`SM-X216B`), held through
`DEVJOB_REQUIRE_UNLOCKED=1 devjob --device <tablet-serial>`, one hold per flow:

1. Confirm the installed app carries its executable native libraries: `pm path` gives the package,
   and the installed `lib/arm64/libproot.so` exists.
2. For each repaired driver, run `DEVJOB_REQUIRE_UNLOCKED=1 devjob --device <tablet-serial>
   scripts/<flow>-driver.sh` and read its exit status, output, screenshots, UI dump and log.
3. View the screenshots each driver captured, not only its green exit status; record what each
   picture showed and every difference from what the driver expects.

Evidence is captured locally under the driver's own directory and is never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)). A flow that
needs a harness or an account the tablet does not have is named in the commit body as blocked on
credentials, never marked green.

## Who else implements this

No reference carries this repository's flow suite, so there is no implementation to port; the
table records the absence as the template requires.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | — | no device flow suite of this repository's shape |
| `vscode@3f3380c668d0` | ABSENT | — | same |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | same |
| `intellij-community@406a27a8da07` | ABSENT | — | same |
| `termux-app@3df69d1da197` | ABSENT | — | same |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | ABSENT | — | the runtime ships no Maestro flows |

**Count:** 0 of 7. The repairs are the repository's own flow and harness maintenance; the
references answer nothing here.

## Implementation inventory

| Concern | Files |
|---|---|
| Shared flow harness | `scripts/maestro-run.sh` (`require_installed_app`, `require_unlocked_device`, `maestro_test`, `run_flow`), `scripts/device-reads.sh`, `scripts/flow-helpers.sh`, `scripts/device-state.sh` |
| Flow suite runner | `scripts/run-all-flows.sh`, `scripts/driver-rules.sh`, `scripts/shard_flows.py` |
| Harness tests | `scripts/reset_notebooks_script_test.py` (the existing fake-`adb` test of `maestro-run.sh`), `scripts/flow_helpers_test.py`, `scripts/debug_build_restore_test.py` |
| Shared entry flow | `.maestro/open-base-space.yaml` |
| The 48 flows and drivers | `scripts/<flow>-driver.sh` and `.maestro/<flow>*.yaml` for each name in the table above |
| Build with the executable libs | `app/build/outputs/apk/debug/app-debug.apk`, `app/build.gradle.kts` (`useLegacyPackaging = true`), `app/src/main/jniLibs/arm64-v8a/` |
| Older-build APK inputs | `scripts/environment-repairs-after-update-driver.sh` (`OLD_APK`, `HEAD_APK`), `scripts/rootfs-advisories-demo-driver.sh`, `scripts/rootfs-alpine-3-23-demo-driver.sh` |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Missing native libs in the installed app | let the flow fail in `open-base-space`; auto-install the current APK in the harness; fail fast as a precondition | auto-install decides which build is under test; a flow failure misreports an environment fault as 18 app faults | fail fast as a precondition, the same contract as `require_installed_app` and `require_unlocked_device`; the install stays an explicit `adb install --no-incremental -r` |
| A flow red for a UI or semantic change | relax the assertion; fix the flow's root cause; change the UI when the flow found a real defect | relaxing hides the mismatch; fixing the UI without checking the design invents a requirement | trace to the first wrong decision — the flow's selector/setup or the UI — and fix it there; any app defect gets a red unit/instrumented test before its fix |
| Older-build APK demos | commit a binary fixture; build it on demand from the parent commit; leave the demo blocked with the exact command | binaries do not belong in git; an on-demand build needs a second checkout | use an explicitly named older build produced from the parent commit at run time, or record the demo blocked on that build in the commit body; never fake the stamp |
| Blocked credential flows | sign in ourselves; bypass; record blocked | signing in touches the user's accounts; bypassing lies | record blocked on credentials in the commit body and keep the PRD row open until the flow can run |

## Gap analysis — ours today vs what the item needs

| Concern | Ours today | Needed | Gap |
|---|---|---|---|
| Precondition for executable native libs | `require_installed_app` checks `pm list packages` only | a clear precondition failure when `<nativeLibraryDir>/libproot.so` is absent | absent |
| 18 `Stop Base` flows | fail on an installed build missing `libproot.so` | small debug build installed; each driver green on the tablet | tablet state fault, not a flow defect |
| 5 `Save tab` flows | fail on the Save tab control assertion | same control found or the flow/UI root cause repaired | present but red |
| 2 Git panel flows | fail on `master` | branch name visible in the panel | present but red |
| 2 `Back to files` flows | fail on the label | navigation label matches the screen's real control | present but red |
| 3 older-build demos | refuse because the older build/stamp is absent | older build supplied or blocked recorded | absent input |
| 3 server/rootfs flows | fail in the framework/server assertion | root cause found and repaired | present but red |
| 15 individual flows | each fails at its own assertion | each driver green on the tablet | present but red |

## Deviations

- No port, domain type or app capability is added by this item. If one of the 48 flows exposes a
  real app defect, the repair is that defect's own red-first test and the PRD names it in the
  task's commit body.
- The suite is not widened beyond the 48 flows OPS-027 filed. A red found later is a new item.
- Evidence stays local and is never committed; the commit body names the driver and what it showed.

## Open decisions

- T5 settles where the older-build APK comes from for the three update/stamp demos: an explicitly
  built older artifact from the parent commit, or a documented blocked state. No binary enters git.
- A flow that needs a harness install or an account sign-in is recorded blocked on credentials; the
  tablet is not signed in and no credentials are added.

## Surface

| Layer | Files |
|---|---|
| harness | `scripts/maestro-run.sh`, `scripts/device-reads.sh` if the lib path needs a shared read |
| harness tests | `scripts/reset_notebooks_script_test.py` or a focused script test beside it |
| flows and drivers | the 48 flow/driver pairs named in the table above, touched only where their root cause lives |
| app code | only where a flow exposes a real defect, with a red unit/instrumented test first |
| durable record | `docs/backlog.md` row, this PRD (deleted on ship) |

## Tasks

One root cause per commit; each flow's driver is run green on `SM-X216B` before its task is
ticked. Code changes follow red → green → refactor.

- [ ] T1 — **Executable-native-lib precondition and the 18 `Stop Base` flows.** Add a red-tested
  precondition in `scripts/maestro-run.sh` beside `require_installed_app` (or a shared helper it
  calls) that reads the installed package's native library directory and fails with a clear
  install-the-build message when `libproot.so` is absent. Test it with a fake `adb` in
  `scripts/reset_notebooks_script_test.py` or a focused test. Install the current debug APK with
  `adb install --no-incremental -r` through the device lock, verify the library, and run all 18
  drivers; record any still-red flow's real cause as its own task.
- [ ] T2 — **The 5 `Save tab: notes.py` flows** (`checkpoint-demo`, `checkpoint-follows-file`,
  `checkpoint-revert`, `document-follows-file-demo`, `document-follows-file-no-reload`): read
  their failing screenshots and dumps, find the shared root cause, repair it, and run each driver
  green.
- [ ] T3 — **The 2 Git panel flows** (`git-panel-branch`, `git-panel-demo`): find why `master`
  is not visible on the Source Control panel and repair the flow or UI; both green.
- [ ] T4 — **The 2 `Back to files` flows** (`new-python-file`,
  `recents-records-what-was-opened`): find the navigation label/control root cause and repair
  it; both green.
- [ ] T5 — **The 3 older-build APK demos** (`environment-repairs-after-update`,
  `rootfs-advisories-demo`, `rootfs-alpine-3-23-demo`): produce the named older build from git
  history at run time (no binary committed) or record each blocked in the commit body; run the
  green ones on the tablet.
- [ ] T6 — **The 3 server/rootfs flows** (`docker-demo`, `jd107-web-frameworks`,
  `language-server`): reproduce each first failing assertion, find its root cause, repair it,
  and run each driver green.
- [ ] T7 — **Tab-strip and session flows** (`delete-stops-session-demo`, `recreated-path-demo`,
  `renamed-tab-demo`, `tab-middle-press`): diagnose each from its failing frame/dump; fix the
  window setup or flow/UI root cause; all four drivers green.
- [ ] T8 — **Editor, navigation and diagnostics flows** (`debugger-step-continue`,
  `diagnostic-detail`, `leave-a-space`, `rendered-link-demo`): diagnose each, fix root cause,
  all four drivers green.
- [ ] T9 — **Space, terminal and environment flows** (`not-text-demo`, `pip-uninstall-prompt`,
  `project-environment`, `per-space-runtime`, `opencode-narrow-screens`): diagnose each, fix
  root cause, all five drivers green (or blocked on credentials where that applies).
- [ ] T10 — **Image and selection oracle flows** (`cell-frame-wraps-its-numbers`,
  `list-selection`): identify the layout/selection root cause and repair the oracle or UI; both
  drivers green.
- [ ] T11 — **Close.** All 48 drivers green or explicitly blocked with reason; run the gates,
  delete this PRD, and edit the backlog row in place.

## Out of scope

- OPS-027's refactors and the 256 suite drivers it did not run.
- App features outside the 48 flows, and new device support.
- Committing screenshots, logs or APKs; evidence stays local.
- Signing the tablet into a harness account.
