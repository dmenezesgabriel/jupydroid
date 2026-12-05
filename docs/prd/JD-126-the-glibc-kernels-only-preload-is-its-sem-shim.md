# JD-126 — The glibc kernel's only preload is its own sem shim

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

`PerSpaceRuntimeDeviceTest.aKernelOnThatServerSeesTheSpaceAsItsOwnRoot` asserts the environment a
glibc kernel really gets — the gnu payload's `libshm_sem_shim.so` as its one `LD_PRELOAD` — so the
class closes green on `SM-X216B` and can no longer pass while that preload is missing, and can no
longer fail while it is the one the platform requires.

## Demo

Nothing on screen changes; the item's own verification is the instrumented class on the tablet, and
the two flows that run cells through that kernel are re-run beside it. Run by the agent, not a human.

1. At the item's start commit, on `SM-X216B`:
   `adb shell am instrument -w -e class com.jupydroid.app.data.space.PerSpaceRuntimeDeviceTest#aKernelOnThatServerSeesTheSpaceAsItsOwnRoot com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner`
   fails on `ld_preload`, naming `/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so` as the value read.
2. After the change, the whole class:
   `adb shell am instrument -w -e class com.jupydroid.app.data.space.PerSpaceRuntimeDeviceTest com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner`
   answers `OK (7 tests)` and `space-1`'s `kernel-env.out` carries `"ld_preload": "/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so"`.
3. `ANDROID_SERIAL=<tablet> scripts/per-space-runtime-driver.sh` re-runs `space-python` and
   `space-packages` beside the class: a terminal answers `python3` and a kernel cell imports
   `tabulate` out of `pkgs/`, so the kernel still executes with that preload in place.

## Who else implements this

No reference ships this repository's device test, so there is nothing to compare an API or a screen
against. The only row with a real answer is the shipped rootfs, which is where the payload the kernel
runs is built.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | — | ships no Jupydroid device test of a Space's kernel environment |
| `vscode@3f3380c668d0` | ABSENT | — | same |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | same |
| `intellij-community@406a27a8da07` | ABSENT | — | same |
| `termux-app@3df69d1da197` | ABSENT | — | a proot terminal, not a kernel environment to assert |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | PRESENT | `tools/rootfs/gnu/Dockerfile` | builds the glibc `libshm_sem_shim.so` into the gnu payload at the multiarch path the kernel env names |

**Count:** 1 of 7, and that one is our own image. The references answer nothing here: the fact is
this kernel's measured environment, not a feature any of them carries.

## Implementation inventory

No reference implementation exists to port. The files the executing session must open:

| Concern | Files |
|---|---|
| the stale expectation | `app/src/androidTest/java/com/jupydroid/app/data/space/PerSpaceRuntimeDeviceTest.kt:102` (`"ld_preload" to ""`), probe at `:196` |
| the production answer | `app/src/main/java/com/jupydroid/app/data/space/SpaceKernelSpec.kt:94-106` — `GNU_SHM_SEM_SHIM`, `gnuKernelEnv`, and `DEFAULT_KERNEL_ENV`'s emptied `LD_PRELOAD` |
| the interpreter the probe reports | `app/src/main/java/com/jupydroid/app/data/space/InRootPrograms.kt:20` — `GNU_INTERPRETER = "/opt/gnu/python/bin/python3.12"` |
| where the shim is built | `tools/rootfs/gnu/Dockerfile:152-162` — gcc against the glibc payload, `strip`, then a probe run with it preloaded |
| the unit test that already pins it | `app/src/test/java/com/jupydroid/app/data/space/SpaceKernelSpecTest.kt:53-68` |
| the decision | `docs/adr/0180-posix-named-objects-live-as-files-in-dev-shm-and-publish-by-renameat2.md`, which amends `docs/adr/0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md` |
| the device run | `scripts/per-space-runtime-driver.sh` — deletes `space-1`, runs the class, pulls `kernel-env.out`, re-runs the two flows |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| which side is wrong | the test's expectation → change the test; production → stop preloading the shim into glibc kernels | changing the test is only right if the shim is required; changing production would break `sem_open` in every glibc kernel | the test, because the probe reports the gnu interpreter and ADR-0180 requires a glibc-linked `sem_open` interposer there; ADR-0166 forbids only *musl-linked* preloads |
| how the test names it | import `SpaceKernelSpec.GNU_SHM_SEM_SHIM` → the test computes its expectation with production code; an in-root literal → the test states the fact | the constant cannot go stale but proves nothing (it moves with the code); the literal fails if the shipped payload or the spec changes | the literal, so the test is a contract on the kernel's environment rather than a mirror of the writer |
| where the assertion lives | inside the in-root `expected` map → the failure says "names outside space-1's root", which an empty preload does not; its own assertion → the message states the shim rule | one more statement | its own assertion, because the map's message is about paths outside the root and this expectation is about which preload is present |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| the kernel env written by the app | `SpaceKernelSpec.gnuKernelEnv` preloads the shim where the payload carries it (`SpaceKernelSpec.kt:103-106`) | the shipped rootfs builds that shim | complete |
| the unit test of that env | `SpaceKernelSpecTest` pins the shim path | — | complete |
| the device test of that env | `PerSpaceRuntimeDeviceTest:102` still expects `""` | — | **stale**: written 2026-11-20 (`2eb80b8ea`), six days before the shim landed (`877f4b839`) |
| the backlog row's attribution | `docs/backlog.md` says `SpaceRuntime.sigsysHandler` writes it | — | wrong: that writer emits the *musl* `PRELOADS`; the reported path is the gnu payload's, written by `SpaceKernelSpec.gnuKernelEnv` |
| the reproduction | `scripts/per-space-runtime-driver.sh` runs the class and pulls the kernel's JSON | — | present |

## Deviations

None. The test keeps its shape and its literal style; only the expected value and its sentence
change.

## Open decisions

None. The item's own rule settles it: the interpreter the same probe reports is `GNU_INTERPRETER`
(glibc), so the glibc-linked sem shim is the preload that kernel must carry, and the expectation is
the thing that predates it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — (production is correct and untouched) |
| `data/fake` | — |
| `ui/<screen>` | — |
| `di/AppContainer` | — |
| unit tests | — (already pins the shim) |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/data/space/PerSpaceRuntimeDeviceTest.kt` |
| `.maestro/` flow + `scripts/` driver | `scripts/per-space-runtime-driver.sh` (existing, re-run) |

## Tasks

- [ ] T1 — the device test's preload expectation names the gnu payload's sem shim, and its sentence
  says why that is the only preload a glibc kernel may carry; verified red first on the tablet (the
  failure naming `/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so`), then the class green on
  `SM-X216B`, then the driver's two flows. Commit `test(space)`.

## Out of scope

- The seccomp-log assertion that reads every session a Space ever ran — [`JD-127`](../backlog.md).
- The documented local gate running an aggregate `detekt` task the commit gate avoids —
  [`JD-128`](../backlog.md).
- Any change to the musl preload list or the tracer's refusal split — production is not what this
  item repairs.
