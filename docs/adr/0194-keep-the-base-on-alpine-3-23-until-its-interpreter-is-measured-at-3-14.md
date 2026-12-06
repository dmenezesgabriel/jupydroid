# ADR-0194 — Keep the base on Alpine 3.23 until its interpreter is measured at 3.14

Status: accepted
Date: 2026-12-05

## Context

Dependabot pull request #38 moves the three `FROM` lines of `tools/rootfs/Dockerfile` from
`alpine:3.23@sha256:469c9ea4…` to `alpine:3.24@sha256:f59abe65…`. The 3.23 digest is deliberate
([ADR-0156](0156-the-rootfs-scan-reads-the-image-we-build-because-alpines-base-lags-its-repository.md)):
it was the longest-supported release that keeps the image's Python 3.12. The pull request is a
signal only until the image is rebuilt from it and the kernel answers a cell on the tablet
(ADR-0156), and `scripts/rootfs_scan_config_test.py` holds every stage to the 3.23 digest, so CI
refuses the tag bump by design.

Read from `https://dl-cdn.alpinelinux.org/alpine/v3.23/main/aarch64/APKINDEX.tar.gz` and the same
path under `v3.24` on 2026-12-05:

| Package | 3.23 | 3.24 |
|---|---|---|
| `python3` | 3.12.16-r0 | **3.14.10-r2** |
| `musl` | 1.2.5-r24 | **1.2.6-r3** |
| `busybox`, `busybox-binsh`, `ssl_client` | 1.37.0-r31 | 1.37.0-r32 |
| `libcrypto3`, `libssl3` | 3.5.10-r0 | 3.5.10-r0 |
| `zlib` | 1.4-r0 | 1.4-r0 |
| `git` | 2.52.1-r0 | 2.54.1-r0 |
| `py3-pip` | 25.1.1-r2 | 26.1.2-r1 |

Alpine 3.23 was released on 2025-12-04 and receives security fixes until **2027-11-01**; 3.24 was
released on 2026-06-09 and is supported until 2028-06-01 (the release table at
`https://alpinelinux.org/releases/`, read the same day).

The base is not the only thing that moves with the tag:

- **The interpreter jumps two minors, not one.** The image's musl CPython goes 3.12 → 3.14. Five
  `COPY … /usr/lib/python3.12/site-packages` lines and the final
  `compileall /usr/lib/python3.12` in `tools/rootfs/Dockerfile` name the tree 3.14 does not read.
  Measured: the shipped stage on the 3.24 digest builds through the locked wheels and then fails
  its own kernel gate with `ModuleNotFoundError: No module named 'jupydroid_kernel'`, because the
  module and `jupydroid_usersite.pth` were copied into 3.12's site-packages. A migration moves
  those paths first, then re-proves the kernel, the user site ([ADR-0164](0164-an-interpreter-in-a-space-adds-its-user-site-before-the-first-install.md))
  and every probe the Dockerfile runs.
- **The lock re-resolves with real drift.** `requirements.lock` still installs under 3.14 — its
  hashes cover every file of each pinned release, measured by building the shipped stage's
  `pip3 install --require-hashes` on the 3.24 image — but recompiling it for `--python-version
  3.14` gives 174 packages against today's 181, 74 version changes, 8 packages dropped
  (`authlib`, `jaraco-classes`, `jaraco-context`, `jaraco-functools`, `jeepney`, `keyring`,
  `more-itertools`, `secretstorage`) and `lazy-importer` added. That is a re-lock of its own, not
  a tag bump.
- **The measured cpython and libc work would be re-opened.** The four interposers
  (`getaddrinfo_shim.c`, `proc_fd_shim.c`, `shm_sem_shim.c`, `musl_at_shim.c`) and the SIGSYS
  reporter were measured on musl 1.2.5 and CPython 3.12 ([ADR-0003](0003-musl-not-glibc-and-arm64-only-at-runtime.md),
  [ADR-0005](0005-interpose-getaddrinfo-rather-than-redirect-resolv-conf.md),
  [ADR-0006](0006-build-busybox-here-with-suid-compiled-out.md),
  [ADR-0008](0008-work-around-two-android-hazards-inside-cpython.md)). 1.2.6 is a new libc and
  3.14 a new interpreter, so each one is re-measured on the tablet before the base moves.
- **The cell-side wheel set does not change.** Cells run the gnu payload, a separate glibc CPython
  3.12 ([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)), so
  what a Space's `pip` can install remains `cp312` manylinux aarch64 wheels — measured on
  2026-12-05 for `numpy`, `scipy` and `tabulate` with `scripts/read_wheel_platforms.py`. The
  Alpine tag moves the server's interpreter, not the notebook's.
- **The scan is clean either way, with the lock's pip.** The 3.24 stage's apk package set alone
  reports one Medium, `pip 26.1.2` (`GHSA-qwm4-qh6w-59xr`, fixed in 26.2.0), which both the
  current lock and the 3.14 lock replace with 26.2.2; with that pip the same set scans
  `No vulnerabilities found`. 3.23 is scan-clean today after the zlib, OpenSSL and busybox pins
  (ADR-0156), and has 11 months of security fixes left.

Nothing forces the move now. The failure that made the busybox pin necessary came from 3.23's
repository and was answered there; 3.23 keeps publishing fixes until 2027-11-01.

## Decision drivers

- A base move is an interpreter move here; treat it as one change, measured once and whole.
- No advisory is waived, and no package pin is dropped to make a tag bump pass (ADR-0156).
- Keep the time between a supported interpreter and an unsupported one visible, not implicit.

## Options considered

| Option | Pro | Pro's cost |
|---|---|---|
| Merge the tag bump and fix what fails | The base is current | It ships a 3.14 image whose kernel module sits in 3.12's path, or a half-migrated image; the shims and cpython probes are unmeasured on the new libc |
| Migrate now, re-locking and re-measuring | 7 more months of support | A 74-package drift, five path moves and a device measurement campaign, all before the next planned item, for no advisory |
| **Stay on 3.23 with a dated revisit and a forced-early trigger** | Every measurement the image depends on stays valid; the work is scheduled while support remains | 3.23 leaves support on 2027-11-01; the migration must land before then |

## Decision

**Keep every stage on `alpine:3.23@sha256:469c9ea4…`. Do not merge pull request #38.** Revisit by
**2027-05-01** — six months before 3.23's end of support on 2027-11-01 — or earlier when either
of these becomes true:

- a `3.23/main` advisory has no fix in 3.23 and only a 3.24 one, so the pin cannot answer it; or
- a package the Space needs stops publishing a musllinux aarch64 wheel for CPython 3.12.

The migration, when it happens, is one change: move all three stages to one 3.24 digest; re-pin
`busybox`, `busybox-binsh` and `ssl_client` at 1.37.0-r32 (and the other pins if the 3.24
repository has moved them); move the five `python3.12` site-packages paths and the `compileall` to
3.14; recompile `requirements.lock` (or adopt it unchanged only if its drift is accepted and
written down); re-run every probe in the Dockerfile; re-measure the four interposers and
ADR-0008's cpython hazards on `SM-X216B`; rebuild both ABIs; scan with the pinned grype; bump
`BUNDLED_ROOTFS_VERSION`; and prove on the tablet that a cell runs, the terminal starts, a Space
`pip install` works and `numpy` and `scipy` import.

## Consequences

- The image keeps a CPython 3.12 server for roughly eleven more months, and every measurement the
  current shims and probes carry stays valid until the migration lands.
- A future reader will be tempted to merge the Dependabot tag bump because it is only a version
  number. It cannot pass `scripts/rootfs_scan_config_test.py`, and with the digest test updated it
  would fail the Dockerfile's own kernel gate — measured above. The tag is not the change; the
  interpreter is.
- The end-of-support date is recorded here, in ADR-0156, and in the Dockerfile's header, so the
  work cannot quietly outlive its window. Pull request #38 is closed with a pointer to this
  decision rather than left open as a standing merge candidate.
