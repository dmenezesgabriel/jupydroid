# JD-117 — The shipped APK carries only what runs

Milestone: `M13` · State: open · Depends on: — · Closes: `GAP-223`, `GAP-224`

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A person downloads a release that is arm64-only, minified, carries one rootfs payload and no
test or source material, and every feature still runs after the update.

## Baseline the tasks are measured against

This is a packaging item, so the numbers are the artifact and the command is the reproduction:

```
python3 scripts/read_apk_payload.py app/build/outputs/apk/release/app-release-unsigned.apk
apk_bytes: 221868421
assets   139   165142273   74.5%   165.1 MB
dex        4    54166416   24.4%    54.2 MB
lib/arm64-v8a  4  764552    0.3%
lib/x86        2  245399
lib/x86_64     2  237499
lib/armeabi-v7a 2 202622
```

- `isMinifyEnabled = false` and no `app/proguard-rules.pro` exists (`app/build.gradle.kts`).
- The two blobs share no member path: base 104,154,930 B, gnu 60,685,091 B.
- The release's `assets/space-tools/` carries `docker_test.py`, `jupydroid_proot_test.py` and
  `ruff.toml`.
- The base blob carries 6 `*.pdb` (15.3 MB), 128 `*.map` (12.6 MB) and 57 C/header files
  (6.5 MB) inside `site-packages`, measured with `tarfile` over the `.tzst` the APK ships.

### Completeness & UX states

The surface of a packaging item is the install itself.

| Dimension | Expected behavior |
|---|---|
| Loading | The install is the platform's; no new screen. A Space keeps its data across an APK update (same application id and signing key). |
| Empty (with actionable CTA) | n/a — no screen is added or removed. |
| Error (cause + recovery / retry) | An install that cannot extract the bundled payload keeps the existing error path (`BaseSpaceInstaller` / `SpaceGnuImageInstaller`), with the asset named. |
| Success | A Space created after the update starts, runs a cell, opens a terminal and runs `docker --help`; the AI panel, Git panel, debugger and language server work as before. |
| Persisted after kill & relaunch | A Space's notebooks, settings and environments survive the update; a relaunch reads the new APK's payload only when a bundled version bumps. |
| Layouts & accessibility | Untouched: no composable, string or target changes. |
| Paired follow-up | — |

## Demo

A release build, not a debug one: the item is about what ships. The signed release is installed
**over** the existing debug install so the Spaces survive, which needs the same certificate:

1. `./gradlew :app:assembleRelease` and sign the unsigned artifact with the local debug key:
   `apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android app-release-unsigned.apk`.
   `pm dump com.jupydroid.app | grep signatures` is identical before and after.
2. `adb install -r` the signed release; `dumpsys package` reports the same `versionName`, and the
   Space list is unchanged.
3. Launch; open a notebook and run a cell (kernel, shim, server migration run from the new APK).
4. Open a terminal and run `jupydroid-env pip --version` and `docker --help`.
5. Open the AI panel, the Git panel, Settings → Licences; attach the debugger to a cell.
6. `read_apk_payload.py` on the installed base APK: assets one payload per Space, no test
   material, dex minified, `lib/arm64-v8a` alone.
7. Kill and relaunch — the Space and its notebook are still there.
8. Restore the debug build afterwards (`adb install -r` the tree's `app-debug.apk`).

Screenshots, UI dumps and `maestro.log` go to `evidence/<step>/` (local, never committed,
[ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

The audit already answered this area: **no reference ships this artifact**
(`docs/research/parity-ledger.md`, the J4 payload paragraph and the verdict table's
`APK and rootfs payload` row: `n/a`). The clones under `reference/` are not in this tree, so no
row below claims a fresh read; they repeat the audit's verdict.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | `n/a` | — | a Python package, no APK |
| `vscode@3f3380c668d0` | `n/a` | — | an asar and per-extension bundles, no APK |
| `vscode-jupyter@f01d80ca0aa0` | `n/a` | — | an extension, no APK |
| `intellij-community@406a27a8da07` | `n/a` | — | a plugin jar, no APK |
| `termux-app@3df69d1da197` | `n/a` | — | an Android app, but it ships no rootfs payload; its bootstrap is fetched |
| `winlator@fb66541b93a4` | `n/a` | — | an Android app with containers, but the audit judged the payload comparison n/a |
| the shipped rootfs | `n/a` | — | the artifact under measurement |

**Count:** 0 of 7. The artifact is this repository's alone; the references give no payload
contract, so the contract comes from the audit's gaps.

## Implementation inventory

| Concern | Files |
|---|---|
| App packaging | `app/build.gradle.kts` (`buildTypes`, `packaging`, `androidResources`), `app/proguard-rules.pro` (missing today) |
| Runtime asset set | `app/src/main/assets/space-tools/`, `app/src/main/assets/install-scripts/`; readers `JupydroidProotShim.kt`, `JupydroidDockerFront.kt`, `JupydroidEnvHelper.kt`, `JupydroidProjectEnv.kt` |
| Rootfs build and staging | `tools/rootfs/Dockerfile`, `tools/rootfs/build.sh`, `tools/rootfs/build-gnu.sh`, `tools/rootfs/stage-app-artifacts.sh` |
| Payload readers | `scripts/read_apk_payload.py`, `scripts/read_rootfs_payload.py`, `scripts/read_apk_native_libs.py` |
| Install path a payload change touches | `BaseSpaceInstaller.kt`, `SpaceGnuImageInstaller.kt`, `AndroidSpaceStartInstall.kt`, `AndroidSpaceInstallers.kt` |
| Release delivery | `.github/workflows/release.yml` |
| Commit gate | `.pre-commit-config.yaml` (`maestro-gate-tests` discovers the space-tools tests), `pyproject.toml` (`[tool.ruff.lint.per-file-ignores]`) |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| ABI filter | all variants vs release only | a debug-only ABI set means the artifact under test is not the one that ships | all variants: `SpaceAbi` lists arm64 alone and `stage-app-artifacts.sh` stages nothing else, so a non-arm64 lib is weight nothing loads |
| Minify | dex only vs dex + resources | resource shrinking can drop a resource read by name | dex + resources; the only name-based reads are assets, which shrinking does not touch |
| Rootfs strip | delete inside the Dockerfile vs a post-export filter | the Dockerfile is the image's one home; a post-export filter also works on the blob already built, on a host with no arm64 binfmt | one filter script invoked by `build.sh`/`build-gnu.sh` after export, so the shipped blob and a future rebuild are stripped by the same code |
| Rootfs delivery | one merged blob vs two blobs and one install pass vs download-on-demand | merging folds the gnu overlay's independent version stamp into base's and re-extracts everything when either changes; a download needs network on first run | open decision below |
| Payload gate | a measurement only vs a gate in `release.yml` | a gate on an artifact CI builds anyway is cheap; a gate nobody runs is prose | one `scripts/check_shipped_apk.py` in `release.yml`, with tests over synthetic APKs |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Evidence | Gap |
|---|---|---|---|
| arm64 only | `SpaceAbi.kt` lists arm64; `stage-app-artifacts.sh` stages nothing else; `build.gradle.kts` filters no ABI | audit `GAP-223` | **absent** at packaging: three ABI groups of zstd-jni ship |
| minified dex | `build.gradle.kts` `isMinifyEnabled = false`; no `proguard-rules.pro` | audit `GAP-223` | **absent** |
| no test material in app assets | three files ship; the same three are live tests under the pre-commit hook | measured in the baseline above | **present but unreachable** split: the tests are real, their home is wrong |
| no source material in the rootfs | `Dockerfile` installs upstream wheels and keeps everything they carry | `read_rootfs_payload.py` | **absent** |
| one payload per Space | `AndroidSpaceInstallers.kt` builds a base and a gnu archive; both stage into assets | measured: zero shared paths | **two deliveries** |

## Deviations

- The arm64-only filter does not stop the app installing on `dev36`: Android accepts an APK with
  no library for the device's ABI, and `SpaceAbi.of` already answers "no Space here" before any
  native code is loaded. The UI suite stays runnable there.
- The rootfs is stripped after `docker export`, not by deleting inside each wheel's install: a
  wheel's files are its own, and a filter states the class (debug symbols, source maps, vendored
  sources) once for both images.

## Open decisions

None of these can be settled by a reference; each is measured here before it is decided, and the
one that outlives the item becomes an ADR.

1. **One rootfs delivery.** (a) merge base and gnu into one archive and one install pass — the
   literal reading of the row; it folds the gnu overlay's `BUNDLE_VERSION` into the base stamp and
   makes an update re-extract everything when either changes. (b) keep two blobs, read "delivery"
   as one install step — near-zero change. (c) drop gnu — refused, it loses every manylinux wheel
   ([ADR-0166](../adr/0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)).
   Evidence needed: the merged blob's size, the install cost of a version bump, and what
   `BaseSpaceInstaller` does to a Space that already holds `/opt/gnu`.
2. **How much of the rootfs strip is safe.** `usr/include/python3.12` must stay (a `pip install`
   that compiles needs it), so the filter names `site-packages` paths, not extensions globally.
   Evidence: a debugger attach and a compiling `pip install` on the tablet after the strip.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/space` | only if a payload contract changes (`BaseSpaceInstaller`, `SpaceGnuImageInstaller`) |
| `data/fake` | — |
| `ui/` | — |
| `di/AppContainer` | — |
| build | `app/build.gradle.kts`, `app/proguard-rules.pro`, `tools/rootfs/`, `.github/workflows/release.yml` |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/`, `scripts/check_shipped_apk_test.py` |
| instrumented tests | none owed: nothing visible to press changes |
| `.maestro/` flow + `scripts/` driver | one flow that starts a Space and runs its shipped tools; `scripts/check_shipped_apk.py` |

## Tasks

- [x] T1 — the shipped `space-tools` set is exactly what the Space opens: the two tests and the
      ruff config move out of `assets/` to `tools/space-tools/`, the hook and lint config follow,
      a JVM test pins the set, and the tablet runs a cell and `docker --help` from the new APK.
- [ ] T2 — the APK carries arm64 alone: `abiFilters` in `defaultConfig`, `check_shipped_apk.py`
      refusing any other `lib/<abi>` group, run in `release.yml`.
- [ ] T3 — the release dex is minified and resources shrunk: R8 on, a real `proguard-rules.pro`,
      the payload gate extended, and the full feature sweep on a release build.
- [ ] T4 — the rootfs blob carries no debug symbols, source maps or vendored sources: one filter
      script called by both build scripts, `check_rootfs_payload.py` in the gate, blob and
      extracted sizes re-measured, debugger attach and a compiling `pip install` on the tablet.
- [ ] T5 — one rootfs delivery per Space: the open decision above, resolved with a measurement,
      an ADR, the backlog rows and the PRD's deletion.

## Out of scope

- Downloading the rootfs on first run: it needs network on a device that has none today, and
  owns its own item if the merged payload still measures too large.
- Play-style App Bundles or dynamic feature delivery: the release ships one APK
  (`.github/workflows/release.yml`).
- Baseline profiles and dex layout beyond what R8 produces.
- The Space's data footprint and scratch: `JD-118`.
