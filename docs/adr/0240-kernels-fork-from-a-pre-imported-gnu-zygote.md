# ADR-0240 — Kernels fork from a pre-imported gnu zygote

Status: accepted
Date: 2026-12-27

## Context

Every default kernel launch pays the same ~1.1 s Python import of `jupydroid_kernel` (ipykernel,
jupyter_client, IPython, debugpy, pyzmq). The spare kernel hides the first launch behind the walk
from Run to the first cell (ADR-0080), but a second notebook's kernel and every kernel restart pay
it again. `SpaceKernelSpec` already writes the kernelspec on every start and `installOnStartOf`
already lays app-shipped files over an existing Space without touching the rootfs version.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep `LocalProvisioner` | One process per kernel; simplest lifecycle | Second kernel and restart pay the import every time |
| Patch ipykernel / jupyter_client in the image | Could share state inside the kernel | Third-party code patched, carried across upgrades; refused by the repository rules |
| **Our own `jupyter_client.kernel_provisioners` entry point** (adopted) | A documented extension point; no third-party edit; falls back to `LocalProvisioner` for every spec it cannot fork | One extra resident zygote process while the server runs; a fresh server pays its import on the first kernel |

## Decision

- `JupydroidKernelProvisioner.install` writes, on every Space start beside `SpaceKernelSpec.install`,
  the provisioner module and a `jupydroid_kernel_provisioner-0.1.0.dist-info` (`entry_points.txt`,
  `METADATA`) into the server's site-packages, and `jupydroid_kernel_zygote.py` into a per-Space
  `jupydroid_zygote` directory beside them which the provisioner prepends to the zygote's
  `PYTHONPATH`; the gnu interpreter's own site-packages lives under the shared read-only `/opt/gnu`
  payload store (ADR-0238), so a per-Space writable directory is the one both can read. No rootfs or
  gnu payload version changes.
- The default kernelspec names `kernel_provisioner.provisioner_name = "jupydroid-zygote"`; registered
  environment specs keep the stock local provisioner, and any other spec or a Space whose user base
  carries its own `ipykernel` takes `LocalProvisioner` in `JupydroidZygoteProvisioner.launch_kernel`.
- The first default launch starts one zygote per interpreter/env key: it imports `jupydroid_kernel`,
  binds a loopback control socket with a per-process token, and forks a child per request. The child
  starts a new session, takes the request's cwd/env/argv, replaces the `-m` `sys.path[0]` entry with
  its own cwd, reseeds `random`, closes the zygote listener, and runs `JupydroidKernelApp.launch_instance()`.
- The zygote's stdin is a pipe held by the server; server exit closes it and the zygote exits. Each
  forked child also watches the original server pid and exits when it disappears, so a server crash
  does not leave orphan kernels. Restart/shutdown/interrupt stay on jupyter_client's own
  provisioner protocol (`poll`, `wait`, `send_signal`, `kill`, `terminate`, `cleanup`), with
  `ZygoteChildProcess` reading `/proc/<pid>/stat` because kernels are not children of the server.
- Fallback covers zygote start failure, fork failure, more than one thread before fork, and a
  missing entry point: a kernel launch never fails because the zygote did.

## Consequences

- Second kernel and restart skip ~1.1 s of imports; the first kernel in a fresh server pays the
  zygote's import instead (hidden by ADR-0080's spare in the UI). One kernel is heavier by the idle
  zygote; two or three kernels share its pages copy-on-write.
- Kernel process command lines are inherited from the zygote (`python -m jupydroid_kernel_zygote`),
  which still matches the existing `jupydroid_kernel` process greps; parentage distinguishes the
  zygote from its children.
- The provisioner files are rewritten on every start, so an APK update reaches Spaces created by an
  older build without a rootfs bump and without re-extracting either image.
