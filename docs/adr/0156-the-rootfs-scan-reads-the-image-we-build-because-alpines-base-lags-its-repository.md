# ADR-0156 — The rootfs scan reads the image we build, because Alpine's base lags its repository

Status: accepted
Date: 2026-11-16

## Context

`grype` over the Alpine base exited 2 on `zlib 1.3.2-r1` (Critical, CVE-2026-4738, fixed in `1.4-r0`), and the base
was `alpine:3.21`, which has reached end of life. The plan was to move to a supported release whose base carries the
fix.

No published base does. Read on 2026-11-16 from the images themselves (`apk list -I zlib` inside each):

| Image | `zlib` in the image |
|---|---|
| `alpine:3.22` (3.22.8) | `1.3.2-r1` |
| `alpine:3.23` (3.23.8, digest `469c9ea4…`) | `1.3.2-r1`, with `1.4-r0` offered by `apk` |
| `alpine:3.24` (3.24.4) | `1.3.2-r1` |
| `alpine:edge` | `1.3.2-r0` |

`1.4-r0` is in `v3.23/main` (built 2026-11-06, read from its `APKINDEX`), so the repository has the fix and the images
do not. An `apk add` of a package the base already holds never upgrades it, so a Dockerfile that only moves its `FROM`
cannot ship the fixed library, and `grype registry:<base>` stays red whichever release it names.

| Reference | Has it | How a shipped userland meets an advisory the base lacks |
|---|---|---|
| `termux-app@3df69d1` | partly | the bootstrap is refreshed by moving its pin; the user runs `pkg upgrade` afterwards |
| `winlator@fb66541` | partly | component archives refreshed only with an app release |
| `jupyterlab`, `vscode`, `vscode-jupyter`, `intellij-community` | no | ship no userland |

No reference scans what it ships against a database, so there is nothing to adopt for the scan itself.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Wait for Alpine to republish the base | No change here | The Critical advisory stays open for as long as Alpine takes |
| Waive CVE-2026-4738 in `grype` | The job goes green | A waiver outlives its reason and hides the next advisory on `zlib` |
| A bare `apk upgrade` in the final stage | Takes whatever is current | Ships a different library on each build, and the build never fails when the fix moves |
| **Pin `zlib=1.4-r0` in the final stage's `apk add`, and scan the built image** | The shipped rootfs holds the fix; the build fails the day the repository drops that version; no advisory is waived | A pin to move by hand, and a scan that builds an image |

## Decision

All three stages start from `alpine:3.23@sha256:469c9ea4…`, the longest-supported release that keeps Python 3.12
(3.24 would move the lock's interpreter). The final stage runs `apk add --no-cache python3 py3-pip git zlib=1.4-r0`.
The Dockerfile's header says why the base alone does not carry the fix, and what to do when `1.4-r0` leaves the
repository: move the pin after reading the advisories it answers, and delete it once a base carries a fixed `zlib`.

The `grype` job builds `tools/rootfs/Dockerfile` for `linux/amd64` on the runner and scans that image with
`--only-fixed --fail-on medium`. It waives nothing, and `scripts/rootfs_scan_config_test.py` fails a `--ignore`,
`--vex`, `--config` or `.grype*` file. The scan of the bare base is gone, because it cannot pass.

The amd64 image stands in for the arm64 one for packages only. `requirements.lock` hashes cover both ABIs and `apk`
resolves one version per release, so the package set is the same; the emulated build `tools/rootfs/build.sh arm64-v8a`
needs is not added to a weekly run. It differs in the x86_64-only `musl_at_shim`, which holds no package.

A Dependabot pull request for the base is a signal only: it is not merged until the arm64 image is rebuilt from it and
the kernel answers a cell on the tablet.

## Consequences

Measured on this host (8 cores), with `grype` 0.121.1 and `osv-scanner` 2.7.0 at the pins in `security.yml`:

- Before: `grype registry:alpine:3.21@sha256:ee16d92f… --platform linux/arm64 --only-fixed --fail-on medium` exits 2 on
  `zlib 1.3.2-r1`, and the same command on the 3.23 digest exits 2 on the same row.
- After: the amd64 image built from this Dockerfile holds `zlib-1.4-r0`, `libcrypto3-3.5.9-r0` and `musl-1.2.5-r24`;
  `grype docker:<image> --only-fixed --fail-on medium` exits 0 with `No vulnerabilities found`, and `osv-scanner scan
  source` over both rootfs locks exits 0.
- The arm64 image `build.sh arm64-v8a` builds (Python 3.12.16, tarball sha256 `2fc2ae2d…`) passes every probe in the
  Dockerfile under qemu, and `grype docker:<image> --platform linux/arm64 --only-fixed --fail-on medium` on it exits 0
  with `No vulnerabilities found`. Run apart from the build, the SIGSYS reporter prints `sigsys reporter armed` on the
  arm64 image, `at_shim_probe.py` prints `at-shim armed` on the amd64 one, and the arm64 image holds no
  `libmusl_at_shim.so`.
- The cold amd64 build, every probe included, took 140 s. The job's timeout moves from 10 to 20 minutes because a hosted
  runner has fewer cores and the scan fetches a database.

The weekly run now fails when the image's own packages gain a fixable advisory, which the bare base never showed for
what `apk add` installs. A fix that Alpine ships only in a newer repository version also fails the build at the pin
instead of passing unnoticed.

## Update 2026-12-02: libcrypto3 and libssl3

The same lag returned for OpenSSL. The digest above still carries `libcrypto3`/`libssl3` 3.5.9-r0, and the weekly
`grype` run failed on three advisories (two High, one Medium) that Alpine fixed in 3.5.9-r1. By then the repository
held 3.5.10-r0 and nothing older, so the shipped stage pins both libraries at that version beside zlib. The two move
together: `libssl3` depends on the `libcrypto3` of its own release. Both `apk` lines in `v3.23/main` are built for
`aarch64` as well as `x86_64`.

- `grype docker:<image> --only-fixed --fail-on medium` over the amd64 image the workflow builds exits 0 with
  `No vulnerabilities found`, and so does the same scan with `--platform linux/arm64` over the arm64 image
  `build.sh arm64-v8a` builds, which passes every probe in the Dockerfile under qemu.
- The rebuilt arm64 tarball changes the listing in `THIRD_PARTY.md` by more than OpenSSL: `apk add` leaves
  `libexpat`, `libffi` and `py3-pip` unpinned, so a rebuild takes whatever the repository holds that day.
- `BUNDLED_ROOTFS_VERSION` moves in its own change so installed Spaces take the new image.

## Update 2026-12-05: busybox

The same lag returned for busybox. The digest above carries `busybox`, `busybox-binsh` and `ssl_client` 1.37.0-r30,
and the weekly `grype` run failed on `CVE-2026-140044` (High), which Alpine fixed in 1.37.0-r31. The advisory is
`busybox-extras-openrc`'s `httpd` init script: under OpenRC it starts BusyBox's httpd as root in `/` when
`HTTPD_OPTS` is unset. This image installs neither OpenRC nor `busybox-extras-openrc`, and the `/bin/busybox` a
Space runs is built from upstream source in the `busybox-builder` stage and copied over the package's own binary
last. The flaw was not reachable here, and the pin changes none of the bytes that execute.

It is pinned anyway, at the version `v3.23/main` builds for both ABIs, because no advisory is waived: the three
subpackages join zlib, libcrypto3 and libssl3 in the shipped stage's `apk add`, and the build fails in a future
where the repository no longer holds 1.37.0-r31 rather than scanning green on a base that does.

- `grype docker:<image> --only-fixed --fail-on medium` over the amd64 image the workflow builds exits 0 with
  `No vulnerabilities found`; the same scan with `--platform linux/arm64` over the arm64 image
  `build.sh arm64-v8a` builds exits 0 as well.
- The image's apk database lists the three packages at 1.37.0-r31 while `/bin/busybox` remains the source-built
  binary: it prints the `BusyBox v1.37.0` banner and carries neither the `check_suid` fingerprint nor a
  `libutmps` mention, against the base image's own binary, which carries the fingerprint.
- The shipped arm64 tarball passes `scripts/check_busybox_seccomp.py`, and `BUNDLED_ROOTFS_VERSION` moves in its
  own change so installed Spaces take it.

## Update 2026-12-05: Alpine 3.24 is deferred until its interpreter is measured

A Dependabot pull request moved the three `FROM` lines to `alpine:3.24`; it was evaluated and closed rather than
merged. 3.24 carries musl CPython **3.14.10** and musl **1.2.6**, against 3.12.16 and 1.2.5 here, so the tag
is an interpreter move: the Dockerfile's five `python3.12` site-packages paths, the requirements lock, the four
interposers and ADR-0008's cpython measurements all move with it. The shipped stage on 3.24 fails its own kernel
gate (`ModuleNotFoundError: No module named 'jupydroid_kernel'`) until those paths move.

The release stays on `alpine:3.23@sha256:469c9ea4…`, which receives security fixes until **2027-11-01**. The
migration is planned for before **2027-05-01**, or earlier if a 3.23 advisory has no fix in 3.23.
[ADR-0194](0194-keep-the-base-on-alpine-3-23-until-its-interpreter-is-measured-at-3-14.md) records the measured
versions, the support dates, the scan result and every step the migration owes.

## Update 2026-12-23: the busybox pin moved to r34, and the scan is the shared workflow's

The pin did what it was written to do. `v3.23/main` stopped serving `busybox`, `busybox-binsh` and `ssl_client`
1.37.0-r31 for `x86_64` and `aarch64` alike (it holds 1.37.0-r34, read from both `APKINDEX.tar.gz` files), so the
`grype` job's image build failed at `apk add` on every run of `main` instead of shipping an older tree. The three
move together to 1.37.0-r34; `zlib` 1.4-r0, `libcrypto3` and `libssl3` 3.5.10-r0 are still served.

- `grype docker:<image> --only-fixed --fail-on medium` over the amd64 image built from the Dockerfile exits 0 with
  `No vulnerabilities found`.
- The scan and its pinned grype are now `reusable-actions`' `security-container.yml`; this repository passes only
  the Dockerfile and context, and `scripts/rootfs_scan_config_test.py` holds the call to them and to the default
  `medium` threshold, since the build and the scan are no longer in this file to read.
- `BUNDLED_ROOTFS_VERSION` and `THIRD_PARTY.md` (read from the shipped arm64 tarball) move with the next rebuilt
  rootfs, in their own change.
