# ADR-0183 — Docker guests are sibling proots spawned over a socket, driven by a proot-distro front

Status: accepted
Date: 2026-11-28

## Context

A Space is a proot tree: every process inside it is already a ptrace tracee of the app's
`libproot.so`. Anything that wants to be a *container* inside the Space hits that fact head-on,
and the candidates were measured against it:

- **Nested proot.** A tracee cannot trace — `proot` launched inside the Space cannot ptrace
  children of its own, so a guest rootfs cannot run under an in-Space proot at all. The Linux
  rule, not a bug of ours.
- **`dockerd` under proot** (`apk add docker containerd runc`, vfs driver, bridge/iptables
  off). Measured: `failed to start containerd: exec: "containerd": executable file not found
  in $PATH` — dockerd stats `/usr/bin/containerd` fine under `proot -v 5`, so the binary
  resolves; the child `execveat` never translates its path. Every Go binary's children hit
  the same wall, and the shipped proot does not fake `execveat` — teaching it that is a
  `tools/proot` patch of its own if ever taken.
- **proot-distro** (upstream, pinned at SHA `f8abdd9957f8`): a dependency-free
  Python implementation of the docker CLI surface — registry pull, a Dockerfile build
  engine, run/exec/login — that drives an external `proot` binary named by `PD_PROOT_BIN`.
  Measured working end-to-end on the device once its proot calls route out of the Space.
  It is GPL-3.0, so it is never vendored: the Space's install step `pip install`s it into
  `/pkgs`, the same way `ipykernel` lands.

Two more platform facts shaped the decision, both measured on SM-X216B: a guest's libc must
get the shim built for *it* — the musl `proc_fd`/`shm_sem`/`sigsys_report` set versus the
gnu `shm_sem`/`link` set plus `PROOT_SIGSYS_ENOSYS`, never crossed (ADR-0166's cross-loading
rule) — and a Space shares the device's network namespace, so there is nothing to publish
ports to (ADR-0181).

## Decision drivers

- The only mechanism that can exist must come first: a sibling proot spawned by the app is
  the sole way a guest rootfs can run at all.
- Favour a hardened component over a new one: pd's pull/build/run is already the measured
  engine; a Kotlin builder would reinvent it.
- The feature must degrade honestly: what the platform cannot do is declined by name, not
  silently half-run.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `dockerd`+containerd in the Space | The real daemon, Engine API | execveat wall — measured dead before any mount/iptables question |
| In-Space proot wrapper | No app-side service | A tracee cannot trace — nothing runs |
| Sibling spawn + `docker` front over pip-installed proot-distro | Siblings work, pd is measured, the front is thin | One more service lifecycle; pd is GPL so it rides in by pip, not the image |
| Kotlin mini docker engine | No Python dep | Reinvents pd's pull/build/OCI surface |

## Decision

Guests run as **sibling** proots the app spawns, and `docker` on the Space's PATH is a
Python verb-map onto `proot_distro.command_*` — pip-installed, never vendored.

Concretely: `SocketProotLauncherService` listens on the abstract unix socket
`jupydroid-proot-<spaceId>` (a filesystem socket is unbindable on minSdk 32); the Space's
`PD_PROOT_BIN` shim serializes argv/cwd/env — plus an fd-passed pty slave when its stdin
is a tty — and relays stdio, signals and the exit code. `SiblingProotTranslation` turns
the pd-shaped argv into a host-side `libproot.so` launch with `--kill-on-exit`, and
`GuestPreloadPolicy` binds the guest's own libc's shim set and refusal env at that one
spawn point. `docker.py` translates 15 docker verbs onto the pd commands; `--network`
accepts `host` only, `-p` is consumed with a printed note, `-d` is declined (a sibling
dies with the Space), and the raw engine stays reachable as `pd`/`proot-distro`.

## Consequences

- Container lifecycle is the Space's: the socket dies with the server and
  `--kill-on-exit` reaps the spawn, so there is nothing to detach into — `-d` is declined
  by name rather than faked.
- Interactivity follows the pty, not the flags: the front drops `-i`/`-t` because the shim
  fd-passes a pty whenever the terminal's stdin is one, and `docker run -it alpine sh`
  shows a real guest prompt on the tablet.
- `docker build` is real: pd's engine writes the built manifest into its own cache, so
  `docker run <built-tag>` resolves it locally the way `docker run` of a cached image does.
- A server in a guest answers device apps on the shared loopback with no forwarding — the
  demo's `webbox` guest (alpine + fastapi/uvicorn, `docker build`-made) returned `200 OK`
  to Chrome's `GET /` on `127.0.0.1:8137` on the tablet. A connect from *inside* the Space
  to the same listener never returned in the same runs — measured asymmetry, recorded as
  `GAP-213`, not fixed here.
- `-d` declined in the front does not mean detached cannot happen: the Space shell's own
  job control (`docker run webbox &`) serves as the detach, and the container dies with
  the Space like every session does.
- The `execveat` limitation stands and is named here rather than silently absorbed: Go
  binaries' children lose path translation under the shipped proot. Everything this item
  runs is invoked *by* proot, never by a Go parent, so it does not block; teaching the
  patched proot `execveat` is its own `tools/proot` item if taken.
- Engine-API tooling (`DOCKER_HOST`, testcontainers) is a follow-up if ever wanted — the
  socket service already owns the hard half — but nothing in this decision builds for it.
