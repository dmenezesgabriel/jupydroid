# JD-107 — The common web frameworks install and run

Milestone: `M12` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A user who runs `%pip install streamlit` (or gradio, fastapi, flask) in a notebook then opens the
Space's terminal runs the framework's own documented command — `streamlit run`, `gradio app.py`,
`uvicorn main:app`, `flask run` — by name, verbatim, and its server answers on the loopback port it
prints. The printed `http://localhost:<port>` link taps through the terminal's existing link path
into the device browser, which shows the app. No port forwarding is needed or built: the Space
shares Android's network namespace, so a server bound to `127.0.0.1` in the Space is already on the
device's loopback (measured below).

## Measured — 2026-11-28, SM-X216B, `run-as` + proot probes

The two-interpreter split (ADR-0166, ADR-0164): musl `/usr/bin/python3` runs the server and the
terminal (`PYTHONUSERBASE=/pkgs`); glibc `/opt/gnu/python/bin/python3.12` runs the default kernel
with `PYTHONUSERBASE=/pkgs-gnu`, `LD_PRELOAD=""`, `PROOT_SIGSYS_ENOSYS=1`
(`SpaceKernelSpec.DEFAULT_KERNEL_ENV`). So a cell's `%pip` lands in `/pkgs-gnu`.

| Question | Answer |
|---|---|
| `%pip` install, all four frameworks | manylinux aarch64 wheels into `/pkgs-gnu`: streamlit 1.67.0, gradio 6.32.0, fastapi 0.165.0, uvicorn 0.54.0, flask 3.1.3 |
| console scripts written | 21 files in `pkgs-gnu/bin` (`streamlit`, `gradio`, `fastapi`, `flask`, `uvicorn`, `f2py`, `httpx`, …), every one with shebang `#!/opt/gnu/python/bin/python3.12` |
| `streamlit` typed in the terminal | `not found` — derived `PATH` (`SpaceRuntime.environment`) carries `/pkgs/bin`, never `/pkgs-gnu/bin` |
| `/pkgs-gnu/bin/flask` run by path | `ModuleNotFoundError: flask` — the musl env's `PYTHONUSERBASE=/pkgs` shadows the glibc user site; musl `LD_PRELOAD` also reaches the glibc process |
| same script under the kernel env (`LD_PRELOAD=` `PROOT_SIGSYS_ENOSYS=1` `PYTHONUSERBASE=/pkgs-gnu` `PATH=/pkgs-gnu/bin:…`) | runs — `jupydroid-env.sh`'s `kernel_env_run gnu` is the shipped precedent for this env |
| streamlit `:8501` | HTTP 200; `/_stcore/health` → `ok`, reached from the host through `adb forward tcp:8501` |
| fastapi/uvicorn `:8000` | HTTP 200, app JSON — same reach |
| flask `:8899` | HTTP 200, app text — same reach |
| gradio verbatim `gr.Interface(...).launch()` | **`PermissionError: [Errno 13] EACCES`** in `Interface.__init__` → `CSVLogger.__init__` → `multiprocessing.Lock()` → `sem_open` |
| gradio with `flagging_callback=gr.SimpleCSVLogger()` (`__init__` is `pass`, `flagging.py`) | serves HTTP 200 on `:7870` — the per-app dodge exists and works |
| `/dev/shm` in the Space | absent; `-b <dir>:/dev/shm` binds a real dir — plain `open()` creates files there, but glibc `sem_open`/`shm_open` still fail EACCES: glibc's `shm_directory` additionally statfs-checks the dir is a tmpfs, which no unrooted mount can satisfy. musl does not statfs-check, so its `shm_open` works over the bound dir alone — but musl's `sem_open` publishes its name by `link()`, which Android denies an app uid everywhere (`proc_fd_shim.c` measured it first); `renameat2(NOREPLACE)` is permitted and answers the same atomic create — but musl calls its own `link()` directly, not through the PLT (no JUMP_SLOT in the shipped libc), so `libshm_sem_shim.so` interposes `sem_open` itself and runs musl's algorithm with the renameat2 publish (all measured on SM-X216B) |
| other `multiprocessing` uses in gradio | `flagging.py` `Lock` (the measured hit) and `static_server.py` `StaticWorkerPool` (`multiprocessing.Process` — fork, off the default `launch()` path) |
| `sigsys.log` during all of the above | only tolerated `syscall=235` (mbind) — no new refused syscalls from any framework |

Probe mechanics that matter for the tasks: a backgrounded proot child holds the adb shell pipe open —
detached stdio (`</dev/null >/dev/null 2>&1 &`) inside, or the outer `adb` call hangs; proot needs
`PROOT_LOADER`+`PROOT_TMP_DIR` set (`ProotCommand.environment`); `exec-out`/`run-as` heredocs fail
tmpfile creation — write files with inner `printf`. The four frameworks were left installed in
`pkgs-gnu` — a demo that `%pip install`s them again will see `Requirement already satisfied`, which
the magics demo's oracle already accepts.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | PARTIAL | `jupyter-server-proxy` (separate package) proxies `/proxy/<port>` through the notebook server | Server-side proxy exists *because* the kernel is remote; `!pip` vs terminal env is the same unaddressed wart upstream |
| `vscode@3f3380c668d0` | FULL | `src/vs/platform/tunnel/`, `workbench/contrib/remote/browser/remoteExplorer.ts` | The remote agent watches bound ports and opens local tunnels (`remote.autoForwardPorts`) — needed because the remote is another machine |
| `vscode-jupyter@f01d80ca0aa0` | PARTIAL | interpreter selection is global, not per-shell | No two-interpreter split exists to bridge |
| `intellij-community@406a27a8da07` | FULL | port-detection hints + PortForwardingManager | Same remote-server reason as vscode |
| `termux-app@3df69d1da197` | ABSENT | — | Servers bind the device's own loopback directly — our exact topology, and it needs no forwarding |
| `winlator@fb66541b93a4` | PARTIAL | `glibc_patches/sysdeps/unix/sysv/linux/{shmget,shmat,shmctl,shmdt}.c`, `SysVSHMConnectionHandler.java` | Patched-glibc **SysV** shm backed by a Java service — the heavyweight version of our POSIX-sem problem; `sem_open`/`shm_open` unexamined there |
| the shipped rootfs | PARTIAL | `tools/rootfs/gnu/Dockerfile` ships the glibc payload; `tools/rootfs/{sigsys_report,proc_fd_shim,getaddrinfo_shim}.c` are the musl preload-shim precedent | No glibc-side shim ships; `/dev/shm` is not bound |

**Count:** 2 of 7 forward ports — both because their server is remote, which ours is not. None
bridges two interpreters, because none splits them. The gap is ours alone.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Reaching a Space server | vscode/intellij → agent watches ports, opens tunnels; jupyterlab → server-side `/proxy`; termux → shared loopback, nothing | A forwarding layer would proxy the device's own loopback back to itself | **Shared loopback, no forwarding.** Measured above: `adb forward` reaches the Space's servers; the device browser reaches `localhost:<port>` directly; the printed-link → "Open Link?" → browser path is already shipped (`TerminalWebLink`, `IntentExternalLinkOpener`). The story becomes an ADR |
| `pkgs-gnu/bin` console-script visibility | (a) mirror wrappers on PATH; (b) `pkgs-gnu/bin` added to PATH as-is; (c) a `jupydroid-gnu <cmd>` prefix command; (d) sync wrappers only at terminal spawn | (b) resolves the name but still runs under the musl env — the measured `ModuleNotFoundError`; (c) never answers `streamlit run` verbatim, which is the item's complaint; (d) leaves an already-open terminal stale mid-install | **(a) mirrored wrappers + live sync.** Each script gets a same-named `#!/bin/sh` wrapper that execs it under the kernel env (`LD_PRELOAD` glibc-side, `PROOT_SIGSYS_ENOSYS=1`, `PYTHONUSERBASE=/pkgs-gnu`, `PATH=/pkgs-gnu/bin:$PATH`); synced at space start and watched while it runs, so a `%pip` that finishes while the terminal is open resolves on the next typed command. Wrappers sit *after* `/pkgs/bin` on PATH, keeping musl-side installs shadowing (the precedence `SpaceRuntime.environment`'s comment already states) |
| Gradio's `sem_open` EACCES | (a) file-backed POSIX shm/sem interposer in the gnu payload; (b) `flagging_callback` flag per app; (c) an `fstatfs` lie reporting `/dev/shm` as tmpfs; (d) record gradio as a limitation | (b) is a per-app patch — leaves `multiprocessing` (stdlib: `Lock`, `Queue`, `shared_memory`) broken for every package and every cell; (c) works only while glibc's internal check stays shaped as today; (d) is prohibited — a mechanism demonstrably exists | **(a) the interposer, corrected by measurement.** `-b <space>/dev-shm:/dev/shm` fixes musl natively; measured on-device, glibc 2.41's `shm_open`/`shm_unlink`/`sem_unlink` are plain file ops that already work over the bound dir (its statfs check was dropped pre-2.34 — option (c) answered a check that no longer exists) and only `sem_open` fails: it publishes the name by an intra-libc `link()` Android refuses and no preload can reach. So `libshm_sem_shim.so` interposes exactly `sem_open` + `sem_close`, rerunning glibc's own algorithm with `renameat2(NOREPLACE)` as the publish (musl got the same shape in T2). Preloaded by the gnu half of the env everywhere the gnu env is written — kernelspec, script-register and gnu-bin wrappers. ADR-0166's "no preload enters a glibc process" is amended: the preload is *glibc-linked*, carrying POSIX semantics musl already gets for free |

## Deviations

- **No port-forwarding layer, no port UI.** vscode and intellij forward because their server is a
  different machine; ours shares the netns — the page is already on the device's loopback. The
  adopted story is an ADR before this PRD is deleted.
- **The terminal's `python3` stays musl.** The bridge mirrors console scripts, not the interpreter:
  mirroring `/opt/gnu/python/bin` would swap what `python3` means in the terminal and invert the
  musl-terminal side of ADR-0166. Gradio's own docs lead with `gradio app.py`, which the bridge
  covers.
- **Registered environments' `bin/` dirs are not bridged.** A `<project>/.venv` created by
  `jupydroid-env` has the same visibility gap; the mechanism extends to it, but the item's named
  scope is the default kernel's `pkgs-gnu`. Recorded here for a follow-up row, not silently dropped.
- **The gnu env gains a third writer.** `DEFAULT_KERNEL_ENV` (kernelspec), `jupydroid-env.sh`'s
  `kernel_env_run gnu`, and the generated wrappers carry the same glibc env — pinned equal by test,
  the way `jupydroid-env.sh`'s spec shape is pinned to `SpaceKernelSpec.installEnvironment`.

## Open decisions

- The glibc toolchain for compiling the shim inside `tools/rootfs/gnu/Dockerfile` (the stage is
  debian, which ships no cc): apt in a builder stage vs a pinned toolchain fetch. Settled in the
  shim task; the pinning convention of the file's `ADD --checksum` rows applies.
- Whether the shim lives at `usr/lib/aarch64-linux-gnu/` (the multiarch path the payload already
  lays) or `opt/gnu/` — implementation detail of the same task.
- `mq_*` POSIX message queues need a kernel mqueue fs Android likely lacks — a separate finding if
  any package asks for one, not this item.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `SpaceVariables.kt` (`DERIVED_VARIABLE_NAMES` — `PATH` stays derived, its content changes) |
| `domain/port` | — |
| `data/<mechanism>` | `SpaceDirs.kt` (`dev-shm` + the mirror dir, `ensure()`d), `ProotCommand.kt` (`-b` for `/dev/shm`), `SpaceRuntime.kt` (PATH gains the mirror dir), `SpaceKernelSpec.kt` (`DEFAULT_KERNEL_ENV` preload), `AndroidSpaceStartInstall.kt` (bridge sync at start), **new** `data/space/` adapter for the mirror + FileObserver, `JupyterServerLauncher.kt` (terminado spawn unchanged — env flows through it) |
| `data/fake` | whatever fake the new adapter's shape implies |
| `ui/<screen>` | — (terminal link path already shipped) |
| `di/AppContainer` | wiring for the observer's scope |
| rootfs | `tools/rootfs/gnu/Dockerfile` (builder stage + payload file), new `tools/rootfs/gnu/*.c`, `app/src/main/assets/space-tools/jupydroid-env.sh` (`kernel_env_run gnu` preload), new or sibling `space-tools` asset if the wrapper template ships as a script |
| unit tests | sync/mirror semantics, wrapper content pinned to `DEFAULT_KERNEL_ENV`, `SpaceRuntimeTest`'s derived-name equality (`DERIVED_VARIABLE_NAMES` comment says it fails on drift) |
| instrumented tests | device-side probes for musl `sem_open` over the bind and glibc `multiprocessing.Lock()` over the interposer (`ProbeSupport`/`KernelRegisterDeviceTest` precedent) |
| `.maestro/` flow + `scripts/` driver | new demo driver + flows; the terminal-typing idiom is `console-scripts.yaml`'s (type, redirect to file, driver reads back); the link-tap idiom is `terminal-link-tap-*` (dialog names the URL, `require_another_app_resumed` verifies the browser) |

## Demo

Everything runs cells and servers, so the device is the arm64 tablet `SM-X216B` (AGENTS.md rule 2).
The driver is numbered; each server stays running so its page stays openable.

1. Cold start: install, launch, open the base Space. Open a terminal **first** — the bridge must
   answer in a terminal that was open while the installs ran.
2. In a notebook: `%pip install streamlit fastapi uvicorn flask gradio` (already-installed prints
   `Requirement already satisfied` — both outputs are accepted, as the magics driver's oracle does).
3. Back in the terminal, each framework runs its documented command and prints a URL on the grid:
   `streamlit hello` → `http://localhost:8501`; `uvicorn main:app` (mini app written via the
   terminal) → `:8000`; `flask run` → `:5000`; `gradio app.py` → `:7860`. Servers backgrounded so
   the prompt returns.
4. Tap each printed URL → "Open Link?" names it → Open — the driver asserts the browser resumes
   (`require_another_app_resumed`) and curls each port for its page content. **Each framework's
   page is captured as a screenshot in the browser** — streamlit, gradio, fastapi/uvicorn and
   flask each get one frame showing its app actually rendered — and the frames are looked at:
   per framework, the screenshot is the proof it is installable, runnable and reachable through
   the browser, not just that a port answered.
5. Kill and relaunch: every command still resolves by name (wrappers persisted), servers relaunch.

Not `shipped` until this has run on the tablet, with the frames looked at — one browser
screenshot per framework in the evidence set.

## Tasks

- [x] T1 — console-script bridge: the mirror dir in `SpaceDirs` + derived `PATH`, the sync
      (mirrors every regular file in `pkgs-gnu/bin`, removes stale wrappers), the observer during a
      run, wiring at start. Unit tests pin wrapper env to `DEFAULT_KERNEL_ENV`; device-side check
      that a fresh `%pip` script resolves by name in an already-open terminal.
- [x] T2 — `/dev/shm` bind: `dev-shm` dir provisioned + `ProotCommand` `-b` + musl-side
      `shm_sem_shim` interposing `sem_open`, whose `link()` publish Android denies (musl's intra-libc `link` call is not PLT-reachable); device-verified that musl
      `multiprocessing.Lock()` / `shm_open` succeed (the terminal's own `python3` covers it).
- [x] T3 — glibc POSIX shm/sem interposer: `tools/rootfs/gnu/shm_sem_shim.c` interposes
      `sem_open`/`sem_close` only — glibc's `shm_open`/`shm_unlink`/`sem_unlink` measured working
      over the bound dir (the statfs check died before glibc 2.34); reruns glibc's algorithm with
      `renameat2(NOREPLACE)` as the publish. `SpaceKernelSpec.gnuKernelEnv` names the preload
      where the payload carries it, `gnu_ld_preload` mirrors that rule in `jupydroid-env.sh` —
      so the kernelspec, `register`/`create` and the gnu-bin wrappers cannot drift. Payload
      v2. Device-verified: `multiprocessing.Lock()` `lock ok` under `/opt/gnu/python`, and
      gradio 6.32.0's verbatim `launch()` serving `http 200` on :7860 in the terminal
      (`.maestro/dev-shm-gnu.yaml` via `scripts/dev-shm-gnu-driver.sh`). The shm ADR is
      ADR-0180.
- [ ] T4 — the demo driver + flows above, run on `SM-X216B`; the loopback/no-forwarding ADR and
      the gnu-console-script-bridge decision land as ADRs or code comments before the ship commit.

## Out of scope

- Bridges for registered environments' `bin/` dirs — same mechanism, separate row.
- Binding servers to `0.0.0.0`/LAN reach — a different security surface; loopback only.
- A ports panel / auto-forward UX (vscode parity) — nothing to forward.
- SysV shm (`shmget` family) and POSIX `mq_*` — winlator's patched-libc heavyweight; no framework
  in this item asks for either.
