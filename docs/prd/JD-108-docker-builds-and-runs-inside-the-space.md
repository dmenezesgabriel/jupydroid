# JD-108 — Docker builds and runs inside the Space

Milestone: `M13` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A user who opens the Space's terminal types `docker pull alpine`, `docker run alpine sh -c
'echo hello'`, and `docker build -t myapp .` on a Dockerfile — and all three do what they
do on a desktop, at timings a desktop would recognise (pull in seconds, run in tens of
milliseconds, build dominated by the package work the RUN steps do). Underneath, `docker`
is ours: [proot-distro](https://github.com/termux/proot-distro) — a Docker-CLI-shaped
container manager that needs no root, no namespaces, no capabilities, no overlayfs, no
FUSE — pip-installed into the Space, with its `proot` calls answered not by a nested
proot (structurally impossible, measured below) but by sibling proot launches the **app**
performs on its behalf. Containers are host-networked by construction — the Space shares
Android's network namespace, so a container bound to `127.0.0.1` is on the device
loopback exactly like a Space server ([ADR-0181](../adr/0181-a-space-server-is-already-on-the-devices-loopback-and-nothing-is-forwarded.md)).

## Measured — 2026-11-28, SM-X216B, `run-as` + the app's `libproot.so` on the base Space

Every probe ran through the same proot invocation the running server uses, under
`SpaceRuntime.environment` (shim `LD_PRELOAD`, `JUPYDROID_NAMESERVERS`, `/pkgs` user base).

| Question | Answer |
|---|---|
| `unshare -U` (user namespace) | **`EINVAL`** — the SM-X216B kernel has no `CONFIG_USER_NS`. Rootless podman/buildah/runc/crun are dead at kernel level, not configuration level |
| `unshare -m/-n/-p/-i/-u` | **`EPERM`** — no CAP_SYS_ADMIN for an app uid |
| `mount`, `chroot`, `pivot_root` | **`EPERM`** — seccomp/capability denied |
| `/dev/fuse`, userns sysctls | absent/denied — fuse-overlayfs and rootlesskit are dead |
| nested proot (in-root copy of our `libproot.so`) | inner proot launches and begins attach, then dies execve'ing its loader: the loader is under `filesDir` (SELinux denies execve there — the reason `nativeLibraryDir` exists), and a guest cannot name `nativeLibraryDir` because the outer proot translates it away. **Nested proot is structurally impossible** — no configuration changes this |
| `execveat` in shipped proot 5.4.0 | **not in its syscall table** — `src/syscall/sysnums-arm64.h` maps `execve` (221) and `clone` (220), nothing for `execveat` (281). Go's `forkExec` prefers `execveat`, so a Go binary's child escapes path translation. This kills `dockerd`→`containerd`, `containerd`→`containerd-shim`, and every Go tool's spawned children in a proot root |
| `dockerd` under proot (`apk add docker containerd runc`, vfs, iptables off, no bridge, no userland proxy, cgroupdriver=none) | **`failed to start containerd: exec: "containerd": executable file not found in $PATH`** — the `execveat` wall, hit before any mount/iptables wall. `proot -v 5` shows dockerd stat'ing `/usr/bin/containerd` successfully, so the binary resolves; the child exec doesn't translate. `containerd --version`, `docker --version` run fine standalone |
| apk availability (Alpine 3.23) | `docker-cli` resolves (111.5 MiB/54 pkgs), `docker` resolves (335.9 MiB/68 pkgs), `skopeo`/`umoci`/`podman`/`buildah`/`runc`/`containerd`/`fuse-overlayfs` all resolve — all useless here (Go + namespaces). `proot` is not packaged |
| `proot-distro` (`pip install` → `/pkgs`) | installs clean; `command_install` pulls `alpine` from the real registry — auth, aarch64 manifest, 4.0 MiB layer, digest check, extract, resolv.conf/hosts fixups — **5.09 s wall**, container dir 8.9 MB |
| `command_build` on `FROM alpine / RUN apk add curl / RUN echo / CMD` | orchestrates end-to-end: base pull (cached), one proot invocation per RUN step, rootfs snapshot→diff→gzipped OCI layer per step, manifest+`myimg:latest` tag, 4.0 MiB total. Needs only a working `proot` to complete the RUN execs |
| the proot argv pd builds | `--rootfs` (`.` + fchdir pin), `--cwd`, `--change-id=uid:gid`, `--bind=/dev|/proc|/sys`, `--bind` of the container's own shm/sysdata/tmp dirs, `--kill-on-exit`, `--link2symlink`, `--kernel-release`. All three extensions exist in our shipped proot (`strings libproot.so`); `--sysvipc`/`-L` are Termux-only paths, unused here |
| sibling proot on the extracted container rootfs | **~0.02 s** launch: `alpine 3.24.4`, `/bin/sh` interactive-capable, `id` → `uid=0(root)`, `uname`, network+DNS via pd-written `resolv.conf` — all working |
| `apk` inside the container (RUN-equivalent) | fails `Permission denied` without a preload — the same SELinux `link()` denial `libproc_fd_shim.so` answers in the Space. With the shim bound in (`-b <space>/lib/libproc_fd_shim.so` + `LD_PRELOAD`): `apk update` → `OK: 28579 distinct packages`, `apk add curl` installs and `curl` runs |

Probe mechanics that matter: run-as heredocs fail tmpfile creation — probe scripts go in as
base64. `unshare`, `mount`, `chroot` are ENOSYS-class refusals the musl handler logs+returns,
so their exit codes under the preload mean the syscall answered, not that it worked — read the
stderr, not just the code (the numbers above are from the error text, not `$?`).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `proot-distro@f8abdd9957f8` | FULL | `proot_distro/cli.py`, `commands/`, `helpers/docker/`, `helpers/build_engine/` | A Docker-CLI-shaped manager in pure stdlib Python ≥3.9: OCI registry client (pull **and** push), a Dockerfile build engine with layer cache and OCI writer, containers as extracted rootfs dirs, everything exec'd through `proot` — no daemon, no namespaces, no capabilities. GPL-3.0-only, published to PyPI, min Python 3.9 |
| `jupyterlab` | ABSENT | — | No container capability; kernels are processes |
| `vscode` | PARTIAL | `extensions/dev-container-cli`-adjacent (`cli/` talks to a real Docker daemon) | Dev containers assume a working `docker` underneath — it builds on the daemon, doesn't replace it |
| `vscode-jupyter` | ABSENT | — | — |
| `intellij-community` | PARTIAL | `platform/remote-core` Docker integration | Same as vscode: an API client for a daemon that must already exist |
| `termux-app` | ABSENT (the app) | — | proot-distro is the Termux ecosystem's own answer, sitting beside the app, not in it — which is why it is the named precedent |
| `winlator` | PARTIAL | `container/ContainerManager.java`, `Container.java` | "Containers" = `xuser-<id>` dirs inside one shared rootfs, launched via `ProcessHelper`+`box64` — no image pull/build, no registry |
| the shipped rootfs | PARTIAL | `tools/proot/` (our patched proot: `--kill-on-exit`, `--link2symlink`, `--kernel-release` all present), `tools/rootfs/*_shim.c` | The Space itself is the container mechanism — what it lacks is the image/registry/build layer and a way to spawn *sibling* roots |
| `udocker` (evaluated, not adopted) | PARTIAL | — | Its P modes need ptrace (nested proot — dead); its F modes (fakechroot) cover dynamically-linked binaries only and it has **no build command** |

**Count:** 1 of 8 does the whole thing — and it does it on *this exact stack* (Termux, Android,
proot). Its licence (GPL-3.0-only) forbids vendoring it into the APK or rootfs — but it is
published to PyPI, and a `pip install` into the Space's user site keeps it a user-installed
package like every other wheel, never shipped bytes (the same position `jupyterlab-git`'s
server half holds, per §8.4's install-not-vendor rule).

## Implementation inventory — proot-distro@f8abdd9957f80586fb184fdd7d558950b8e641db

Clone: `git clone --depth 1 https://github.com/termux/proot-distro reference/research_repos/proot-distro`.

| Concern | Files |
|---|---|
| Entry + the nested-proot refusal | `proot_distro/cli.py` (`_refuse_nested_proot`, `_COMMAND_HANDLERS` — refusal lives in `main()` only; `commands/*` functions are directly callable) |
| proot binary resolution | `proot_distro/arch.py` (`get_proot_bin` — honours **`PD_PROOT_BIN`** env override, validated as existing+executable; this is the seam the shim plugs into) |
| Run/login proot argv | `proot_distro/commands/login/proot_cmd.py` (`build_proot_args` — `--rootfs` is `.` + fchdir pin; binds `/dev` `/proc` `/sys` + container-local shm/sysdata/tmp) |
| RUN-step proot argv | `proot_distro/helpers/build_engine/run_step.py` (`_exec_proot` — same argv shape plus `--change-id`) |
| Registry client (pull/push/auth/search) | `proot_distro/helpers/docker/` (`pull.py`, `push.py`, `layers.py`, `cache.py`, `transport.py`, `refs.py`, `media.py`, `search.py`) |
| Dockerfile parse + build engine | `proot_distro/helpers/dockerfile.py`, `proot_distro/helpers/build_engine/` (`engine.py`, `stage.py`, `handlers.py`, `run_step.py`, `copy_step.py`) |
| Layer diff / build cache / OCI write | `proot_distro/helpers/layer_diff.py`, `helpers/build_cache.py`, `helpers/oci_writer.py` |
| Layout (containers, sessions, locks, cache) | `proot_distro/constants.py` (XDG dirs off-Termux), `commands/list.py`, `commands/ps.py`, `commands/kill.py`, `commands/remove.py`, `commands/copy.py`, `session.py` |
| Guest fixups | `proot_distro/helpers/rootfs.py` (resolv.conf, hosts, Android uid/gid entries), `shm.py`, `sysdata.py` |
| env reaching the guest | `proot_distro/execenv.py` (filters `LD_*`/`PROOT_*` from image env — relevant to shim preload policy) |
| Hostile-content hardening | `proot_distro/dirfd.py`, `statedir.py`, `atomic.py`, `guestfile.py`, `helpers/tar_extract.py`, `locking.py` |

Disagreements/disparities that decide things:

- **proot-distro execs proot as a child of the guest command** (`os.execvpe`/`subprocess.Popen`).
  Under our Space that child is already traced — measured dead. The mapping is therefore not
  "install pd and call it" but "pd orchestrates; the app supplies the proot". `PD_PROOT_BIN`
  is the override point pd itself offers.
- **Docker CLI is a daemon client; pd is not.** A real `docker` binary needs an Engine-API
  server — writing one in Kotlin duplicates a maintained docker-mimic. The `docker` name is
  delivered by a thin front over pd's `command_*` functions (see trade-offs).
- **pd writes container state under XDG dirs** (`$XDG_DATA_HOME/proot-distro`, cache under
  `$XDG_CACHE_HOME`) — inside the Space's `HOME=/home/jupydroid`, i.e. workspace-visible
  files. It also keys "Termux" behaviour to `IS_TERMUX` (binds, sysdata fakes, package
  bootstrap) — off-Termux it takes the plain-Linux path, which is the path our probes ran.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the container proot runs | (a) nested inside the Space — **measured dead** (loader can't exec from `filesDir`, `nativeLibraryDir` unreachable from a guest); (b) sibling proot the app launches, delegated by a space-side shim | (a) is impossible at the platform level; (b) is the only mechanism and is *whole*: one spawn point covers `run`, `build` RUN steps, `exec`, and every future proot need | **Sibling proot, app-launched.** A per-Space unix-socket service (new adapter) takes `{argv, cwd, env}` from a shim at `PD_PROOT_BIN`, translates in-root paths to host paths under the requesting Space's dir (`/dev`,`/proc`,`/sys` pass through as host binds), spawns `libproot.so`, relays stdio+exit status+signals |
| The `docker` command's identity | (a) real `docker-cli` (apk, 111.5 MiB) + a Kotlin Engine-API daemon implementing `/images/create`, `/build`, `/containers/*` — the whole daemon surface; (b) thin `docker` front over `proot_distro.command_*` | (a) writes a second docker engine to satisfy a CLI whose plugin child-execs *also* die under proot (execveat); (b) reuses a maintained docker-mimic that already covers pull/build/run/ps/rm/cp/push | **`docker` = ours over pd.** The front (space-tools python) maps `docker build|run|pull|push|images|ps|rm|cp|exec|kill|search|login` to pd's functions, sets `PD_PROOT_BIN` to the shim, and bypasses `cli.main`'s nested refusal — honest because no proot ever nests: every proot it triggers is a sibling |
| Builder | (a) proot-distro's build engine — full Dockerfile support minus BuildKit-only flags, layer cache, OCI writer, measured working end-to-end; (b) kaniko — Go static binary: its `execveat` children die like dockerd's, and it wants to own `/` of whatever root it runs in; (c) a Kotlin mini-builder — duplicates (a) | (b) is environment-dead; (c) reinvents a hardened component | **pd's build engine.** Its `RUN` execs flow through the same `PD_PROOT_BIN` shim → sibling proot on the stage's rootfs (the measured `apk add curl` path) |
| Image + container storage | (a) overlayfs — dead (`mount` EPERM, `/dev/fuse` denied); (b) extracted-rootfs-per-container — pd's model, vfs-equivalent | (b) costs a full copy per container; measured alpine = 8.9 MB dir, 4.0 MiB layer, 5 s pull — cheap at this scale | **Extracted rootfs per container** under pd's XDG layout; the layer cache dedups downloads |
| Guest env / preload policy | musl guests (alpine) need `libproc_fd_shim.so` bound+preloaded for `apk` (measured); glibc guests (debian/ubuntu) must NOT get musl preloads (ADR-0166 lesson: wrong libc in-process), need nothing for `apt` — resolv.conf works — but benefit from the gnu shm-sem shim | The daemon binds the Space's shim set and sets `LD_PRELOAD` per guest libc — wrong pairing breaks the guest | Daemon policy: detect guest libc (busybox/musl vs glibc loader in the rootfs) → bind+preload the matching shim set, never the other interpreter's |
| Networking | docker bridge/portmap — dead (`mount`, `iptables`, netns all unavailable); host networking — shared netns | `docker run -p` can't bridge or DNAT; a container bound to `127.0.0.1` is already on the device loopback (ADR-0181) | **Host networking only.** `-p` accepted-and-ignored with a printed note rather than failing; containers bind loopback directly; `0.0.0.0` stays the user's choice |
| Interactive `-it` | (a) line-mode stdio relay — works, but guest programs see pipes not a tty (`sh` loses its prompt, `vi` won't start); (b) pty via fd-passing: the shim `openpty`s space-side and passes the slave fd over the unix socket (`LocalSocket` does SCM_RIGHTS natively; python `sendmsg` is stdlib) | (b) is real TTY but adds an fd-passing path to the protocol | **(b) pty, when the shim's stdin is a tty** — `LocalSocket` exists precisely for this; (a) falls out as the non-tty path |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Spawn a private-root process | `ProotCommand.kt` — argv/env for *the Space's own* root | `proot-distro@f8abdd commands/login/proot_cmd.py` — same argv shape per container | present but **single-root**: nothing launches a proot on a *different* root on request — the sibling-spawn service is absent |
| Container pull/build/list/ps | — | `proot_distro/commands/*`, `helpers/docker/`, `helpers/build_engine/` | absent — supplied by `pip install proot-distro`, not our code |
| Space-side command→app bridge | `GnuConsoleScriptBridge.kt` (file sync direction), `jupydroid-env.sh` (space-tools asset) | — | present as precedent; the socket+shim direction (space asks, app does) is absent |
| Container networking | — | termux/proot-distro: host networking by construction | absent-but-free: shared netns already makes containers loopback-reachable |
| Guest env fixups | `SpaceRuntime.environment`, `PRELOADS` | `proot_distro/helpers/rootfs.py`, `execenv.py` | partial — our preload policy is per-Space; per-guest-libc policy is new |
| `docker` name on PATH | — | — | absent — one space-tools script |

## Deviations

- **The `docker` command is a front, not the moby CLI.** `docker build|run|pull|…` map onto
  proot-distro verbs; flags pd doesn't share are translated or declined with a message, not
  silently swallowed. The escape hatch stays: `proot-distro`/`pd` resolve by their own names.
- **`docker run -p` cannot forward ports** — there is no netns to isolate and no iptables to
  rewrite. The front prints "host networking: -p ignored; the container binds the device
  loopback" once per run, and `--network` accepts only `host`.
- **No daemon, no `docker compose`, no BuildKit flags** (`RUN --mount|--network|--security`,
  `COPY --link|--parents`) — pd rejects them as unsupported; the front passes that verdict
  through rather than faking it.
- **`_refuse_nested_proot` is bypassed by calling `command_*` functions**, never by patching
  the installed package: the check exists because pd-in-proot can spawn no proot — under this
  item it spawns none itself; the app does. If a later pd release moves the check, the front
  adapts in one place.
- **The daemon answers only the requesting Space's own paths.** In-root paths resolve under
  that Space's dir; `..`/absolute escapes and bind sources outside the allowlist
  (`/dev`,`/proc`,`/sys`, the Space tree) are refused — a guest cannot make the app proot into
  another Space or Android's filesystem.
- **proot-distro arrives via `pip`, not the image.** GPL-3.0 — never vendored into APK or
  rootfs; the Space's install step (`pip install proot-distro`) is what delivers it, like
  `ipykernel` into `/pkgs-gnu`.

## Open decisions

- **pty for `docker run -it`.** `LocalSocket` fd-passing (shim `openpty` → slave fd to the
  daemon → child stdio) is the designed path; whether v1 ships it or lands line-mode first is
  settled in the service task by a device test, not by taste — interactive `sh` must show a
  prompt before `-it` is claimed in the demo.
- **`execveat` is a platform gap wider than this item.** Every Go binary's children lose path
  translation under the shipped proot (measured: dockerd→containerd). Teaching our patched
  proot `execveat` is a `tools/proot` patch — its own ADR and item if taken; recorded here so
  the limitation is named, not silently absorbed. It does not block this item: everything we
  run is invoked *by* proot, never by a Go parent.
- **Engine-API compatibility.** If `DOCKER_HOST` tooling ever matters (testcontainers, Gradle
  docker plugins), a small TCP→unix-socket proxy plus a bounded API surface is a follow-up —
  the sibling-spawn service already owns the hard half.
- **`docker exec` semantics.** pd's `login` enters a container as a *new* session rather than
  inside a running one's pid namespace (no namespaces exist). Same capability, different
  word — the front maps it and states the difference in `--help`.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `SpaceVariables.kt` if the terminal env gains `PD_PROOT_BIN` — the front sets it itself, so probably untouched |
| `domain/port` | new `SiblingProotLauncher` port: `launch(argv, cwd, env, stdio) → exit` |
| `data/<mechanism>` | new `data/space/` adapter `SocketProotLauncherService` (per-Space unix-socket listener, path translation, `ProotCommand`-style spawn, stdio+signal relay, `LocalSocket` fd-pass for pty) |
| `data/fake` | `FakeSiblingProotLauncher` (records argv; returns canned exit) |
| `ui/<screen>` | — (terminal already does the drawing; no new screen) |
| `di/AppContainer` | service lifetime on `applicationScope` per Space server, abstract socket `jupydroid-proot-<spaceId>` (built T1: a filesystem `run/proot.sock` is unbindable on minSdk 32 - `LocalServerSocket(File)` does not exist and `android.system.UnixSocketAddress` is hidden; the abstract name scopes per Space just the same and proot leaves a NUL-prefixed `sun_path` untranslated) |
| `app/src/main/assets/space-tools/` | new `docker` front (python) + `jupydroid-proot` shim (python); install wiring like `JupydroidEnvHelper`/`SpaceOpencodeConfig` precedents |
| rootfs | none — pd arrives by `pip`; shims already ship |
| unit tests | protocol codec, path-translation+refusal table, verb-map front output, preload policy per guest libc |
| instrumented tests | `LocalSocket` fd-pass probe; service lifecycle under Space start/stop |
| `.maestro/` flow + `scripts/` driver | new demo driver; terminal-typing idiom is `console-scripts.yaml`'s |

## Demo

Everything runs inside a Space and spawns real processes — the device is the arm64 tablet
`SM-X216B` (AGENTS.md rule 2).

1. Cold start: install, launch, open the base Space, open a terminal.
2. `docker pull alpine` — progress prints; `docker images` lists `alpine`.
3. `docker run alpine sh -c 'echo hello && apk add -q curl && curl --version | head -1'` —
   hello, then curl's banner (the RUN-equivalent path, live).
4. Write a Dockerfile in the terminal (`FROM alpine`, `RUN apk add py3-pip`, `CMD`) —
   `docker build -t pybox .`, then `docker run pybox` runs its CMD; the driver reads back
   redirected output files (terminal Canvas can't be asserted — `dev-shm-gnu` idiom).
5. `docker run -it alpine sh` — prompt visible in the screenshot; `exit` returns to the
   Space shell.
6. **A web framework inside the container, reached in the device browser** — the complete
   experience: extend the image (or a second build) with a framework — e.g. `RUN apk add
   py3-pip && pip install fastapi uvicorn` (or streamlit) — `docker run -d` it serving a
   hello page on its port, tap/enter `http://localhost:<port>` in the device browser, and
   capture the rendered page as a screenshot. proot shares the network stack, so the
   container's server answers on the device's own loopback — no forwarding. The frame is
   looked at: the app inside docker is installable, runnable and browser-accessible, the
   same bar JD-107 set for frameworks in the Space.
7. Timing evidence: `time` around pull/run/build into the verdict file; the commit body
   quotes the numbers against the desktop order of magnitude.
8. Kill and relaunch the Space — `docker images`/`docker ps` state persists.

Not `shipped` until this has run on the tablet, with the frames looked at — including the
in-container framework's browser screenshot.

## Tasks

- [x] T1 — `SiblingProotLauncher` port + `SocketProotLauncherService`: per-Space unix-socket
      listener (abstract name `jupydroid-proot-<spaceId>`, not `<space>/run/proot.sock` -
      see Surface; the service starts/stops with the Space via `watchSiblingProotSpawns`),
      request codec (argv/cwd/env/pty), in-root→host path
      translation with the refusal table, spawn via `libproot.so`, stdio+exit+signal relay.
      Unit tests for codec/translation/refusals; a device-side probe that a spawned guest
      prints back.
- [x] T2 — `jupydroid-proot` shim (space-tools): reads argv+cwd+env, connects to the socket,
      relays stdio/signals, exits with the guest's code; `openpty`+fd-pass when stdin is a
      tty. Pinned by unit tests against a fake service; device-verified through T1's probe.
      (The socket's `<spaceId>` reaches the shim as `JUPYDROID_SPACE_ID`, a new derived
      variable `SpaceRuntime` exports from the Space dir's own name; the shim strips
      `LD_*`/`JUPYDROID_*` from the env it forwards - those name Space-internal paths.)
- [x] T3 — `docker` front (space-tools): verb map onto `proot_distro.command_*`, `PD_PROOT_BIN`
      to the shim, `-p`/network notes, `exec` semantics message; install wiring that
      `pip install proot-distro`s into `/pkgs` like the env-helper installs its script.
- [x] T4 — guest preload policy: daemon binds the Space's `libproc_fd_shim.so` into every
      container and preloads per detected guest libc (musl shim set vs gnu shm-sem set,
      never crossed — ADR-0166's rule); device-verified `apk add` in alpine and `apt` in
      debian guests.
- [ ] T5 — the demo driver + flows above on `SM-X216B`; the sibling-spawn and
      docker-front-over-pd decisions land as ADRs or code comments before the ship commit;
      timings quoted in the commit body.

## Out of scope

- A real `dockerd`/Engine-API daemon, `docker compose`, BuildKit-only Dockerfile flags —
  environment-dead or owned by a later `DOCKER_HOST` item (open decision above).
- `execveat` translation in `tools/proot` — the whole-Go-binary gap, its own item (open
  decision).
- LAN/`0.0.0.0` container exposure and port publishing — same surface as ADR-0181's out of
  scope.
- Per-container resource limits — no cgroups exist to enforce them.
- Registry auth UI/credential storage — `PD_DOCKER_AUTH` env is pd's mechanism; private
  registries work, they just aren't in the demo.
