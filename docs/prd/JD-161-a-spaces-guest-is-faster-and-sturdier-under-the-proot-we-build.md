# JD-161 — A Space's guest is faster and sturdier under the proot we build

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).
>
> This item improves the proot this repository builds (`tools/proot/`, proot-me 5.4.0 plus
> `tools/proot/patches/`) and does not move to Termux's proot or another fork. Every idea below
> comes from `omalauncher@6b30eec9a1ce85c5ef17422e71858267191f9608` (`patches/proot/*.patch`,
> their commit messages, `scripts/proot-bench/README.md`); a patch to proot is GPL like proot, and
> `tools/proot/SOURCE_OFFER.md` already covers our build.

## Outcome

The waits a person meets in a Space shrink on the runtime we ship: a warm `Run` reaches a serving
`api/status` sooner, a kernel answers its first cell sooner, `import pandas` and a pip install cost
less, a SIGKILLed proot leaves no tracee spinning at full CPU, and a tool that hard-links a tree
entry by entry installs instead of failing on proot's own hidden files.

### Completeness & UX states

No screen changes: this item is the runtime under every screen. The rows are the states a Runtime
operation can be in, so a regression has somewhere to land.

| Dimension | Expected behavior |
|---|---|
| Loading | Unchanged shape, shorter: a Run shows Running from tap until `api/status` answers |
| Empty (with actionable CTA) | Unchanged: a Space with no notebooks lists none |
| Error (cause + recovery / retry) | Unchanged: a start that never answers still fails at `START_TIMEOUT` with the log tail; a killed proot no longer leaves a live tracee behind |
| Success | A cell runs, a terminal installs, a Space stops; each measured case's output hashes are identical to the shipped build's |
| Persisted after kill & relaunch | The adopted behaviour is in the binary, not in session state; a relaunch's Run is measured again |
| Layouts & accessibility | `—`: no layout changes |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `JD-144` re-baselines the app's warm boot on the adopted proot |

## Demo

Tablet only (`SM-X216B`): a Space runs nowhere else ([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. Build the shipped proot and stage it (`tools/proot/build.sh`,
   `python3 scripts/stage_proot_patched.py`, `./gradlew :app:assembleDebug`); install; open `base`;
   run a cell.
2. Run `python3 scripts/proot_bench.py --variants shipped,<candidate> --rounds 5` for each adopted
   patch. Every case's median, its speedup's 95 % confidence interval, both output hashes and the
   tablet's thermal reading are in the table.
3. For T2 only: start a shell whose child spins, SIGKILL proot, and read the child's CPU over one
   second and whether it still exists.
4. For T3 only: `cp -al` a tree whose entries were linked through `--link2symlink`, and link 1100
   files named `__init__.py` under 1100 directories; the listing shows the link alone and both
   answer 0.
5. For T4 only: `python3 scripts/proot_affinity_probe.py <shipped>,<candidate>` - the tracer and a
   syscall-heavy tracee on the highest-capacity CPU, the tracee released while it computes, the
   guest still reading every CPU, a guest's own affinity left alone. Then, with a Space running,
   `adb shell` reads `/proc/<pid>/status` and `/proc/<pid>/cgroup` for the app and for its proot
   tree in the foreground, presses Home, reads again and relaunches: a cgroup cpuset cannot be
   made from the shell user, so the app is where Android's own transition is observed.
6. After the last adopted patch: `JD-144`'s five-start warm-boot measurement on the installed app,
   with the same flow, device and reading as its baseline.
7. Kill and relaunch; Run again, so the binary rather than a warm process is what answered.

Screenshots, UI dumps, bench CSVs and `logcat` go under `evidence/<flow-name>/` (local, never
committed, [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `omalauncher@6b30eec9a1ce85c5ef17422e71858267191f9608` | FULL | `patches/proot/0002-pin-syscall-heavy-tracees.patch`, `0003-fast-lane-handshake-and-filter-rule.patch`, `0004-link2symlink-shared-directory.patch`, `0007-kill-tracees-when-proot-is-killed.patch`, `patches/proot/fastpath/fastpath.c`, `scripts/proot-bench/bench.py` | Four measured proot changes and an A/B bench on a real device: EXITKILL, an L2S directory named by inode, tracer/tracee CPU pinning, and a preloaded fast lane; each patch's message carries its measurement |
| `proot-me/proot@v5.4.0` | PARTIAL | `src/tracee/event.c`, `src/extension/link2symlink/link2symlink.c` | The base we build: no `PTRACE_O_EXITKILL`; link2symlink puts its hidden files beside the link with a four-digit suffix that wraps at 1000 per directory and is reserved with `access()`-then-create |
| `termux/proot` | PARTIAL | `patches/proot/0002`, `0004` (the fork the reference patches target) | Newer link2symlink (atomic slots, `PROOT_L2S_DIR`, inode suffix, `linkat(AT_SYMLINK_FOLLOW)`) and the pinning machinery; read through the reference's patches, not vendored |
| `termux/proot-distro@f8abdd9957f80586fb184fdd7d558950b8e641db` | PARTIAL | `proot_distro/commands/login/proot_cmd.py` | Enables `--link2symlink` by default for the same Android `link(2)` refusal this app meets |
| `winlator` | ABSENT | — | Runs containers without proot; no proot performance work to take |
| `termux-app` | ABSENT | — | Its terminal is its own; proot is a package there, not its runtime |
| the shipped rootfs | PARTIAL | `tools/proot/`, `app/src/main/java/com/jupydroid/app/data/space/ProotCommand.kt` | Our build and its staging; `--link2symlink` already on, no L2S directory, no pinning |

**Count:** 1 of 7 has a measured proot improvement set (`omalauncher`); one fork supplies the designs
it patches. The mechanisms are settled by measurement on our build, not ported wholesale.

## Implementation inventory

### `omalauncher@6b30eec9a1ce85c5ef17422e71858267191f9608`

| Concern | Files |
|---|---|
| Kill tracees with the tracer | `patches/proot/0007-kill-tracees-when-proot-is-killed.patch` (`compat.h`, `tracee/event.c`) |
| Hidden hard-link files in one directory | `patches/proot/0004-link2symlink-shared-directory.patch` (`extension/link2symlink/link2symlink.c`) |
| Tracer/tracee CPU pinning | `patches/proot/0002-pin-syscall-heavy-tracees.patch` (`tracee/affinity.c`, `syscall/exit.c`, `GNUmakefile`) |
| The fast lane | `patches/proot/0003-fast-lane-handshake-and-filter-rule.patch`, `patches/proot/fastpath/fastpath.c` |
| The A/B bench | `scripts/proot-bench/bench.py`, `device.sh`, `check.sh`, `variant.sh`, `README.md` |

### `proot-me/proot@v5.4.0` (our tarball, `tools/proot/proot-5.4.0.tar.gz`)

| Concern | Files |
|---|---|
| Tracee options | `src/tracee/event.c` (`default_ptrace_options`) |
| Kill-on-exit today | `src/cli/proot.c`, `src/tracee/event.c` (`--kill-on-exit` is proot's own option, not the kernel's guarantee) |
| link2symlink | `src/extension/link2symlink/link2symlink.c` (`move_and_symlink_path`) |
| Seccomp syscall stops | `src/tracee/seccomp.c`, `src/tracee/event.c` |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Our proot vs Termux's | keep 5.4.0 + patches vs move forks | Termux's is newer but is a different tree, and a fork move re-proves every seccomp and link change this app made | Keep ours; take the reference's designs one at a time |
| Kill tracees | `--kill-on-exit` (normal exits only) vs `PTRACE_O_EXITKILL` | The kernel's option covers SIGKILL; no app code to run | T2, if the red reproduces |
| Hard-link files | beside the link vs one directory named by inode | A shared directory removes guest-visible noise and the suffix ceiling; it is a real change to a working extension | adopted in T3: 2405 files from beside their members to 2402 in `/.l2s`, `cp -al` 1 → 0 |
| Pinning | every tracee vs syscall-heavy tracees only | Pinning a CPU-bound worker would waste a core | adopted in T4: every user case faster, its interval clear of 1.0 — `ls -lR` 4.246 (3.439–4.288), warm boot 1.179, kernel first reply 1.223, `import pandas` 1.126, pip wheel 1.242 — and the `parallel-hash` guard 0.962 (0.893–1.000), not proven slower |
| Fast lane | 1800 lines of preload vs nothing | 2–8× on file-heavy work, but a shared on-disk generation state and forced permissions | T5, only on a measured gap the smaller ideas leave |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference | Gap |
|---|---|---|---|
| Tracees die with a SIGKILLed tracer | `ProotCommand.KILL_ON_EXIT` runs `--kill-on-exit`, which is proot's own atexit path | `omalauncher` 0007 | absent: SIGKILL runs no atexit |
| Hidden files behind faked links | `ProotCommand` passes `--link2symlink` and names `PROOT_L2S_DIR=<root>/.l2s`, where the extension keeps one file per group, slot by inode (`tools/proot/patches/link2symlink-l2s-dir.patch`) | `omalauncher` 0004 / `termux/proot` | closed: the guest sees `/.l2s`, 9999 slots per name, an inode first slot |
| Tracer/tracee locality | `tools/proot/patches/affinity-pin-syscall-heavy-tracees.patch`: the tracer on the highest-capacity CPU, syscall-heavy tracees joining it, computing ones released, `sched_getaffinity` rewritten so the guest sees every CPU | `omalauncher` 0002 | closed: every user case faster in the A/B, `ls -lR` 4.2× |
| A bench that can decide | `scripts/proot_bench.py` over variants under `/data/local/tmp/pb`, six cases, seeded interleave, bootstrap intervals, output hashes, thermal reading | `omalauncher` `scripts/proot-bench` | closed |
| Fast lane | none | `omalauncher` 0003 + `fastpath.c` | absent, and deliberately last |

## Deviations

The bench runs a copied Space under `/data/local/tmp` as the shell user, not the app's process: the
app's Spaces and sign-ins are never touched, and the app's proot binary cannot be swapped without
reinstalling. Its warm-boot case reproduces the shipped server arguments; it is not the app's
`JupydroidSpace` logcat window, so `JD-144` re-measures in-app. Absolute times therefore differ from
the app's; only the variants are compared.

A patch to proot is GPL-2.0-or-later; the source offer already names the pinned tarball and the
patches, and each adopted patch is added there.

## Open decisions

1. ~~Whether 5.4.0's link2symlink can take the shared directory and inode suffix without the newer
   fork's rewrite~~ — settled by T3: it can. The naming decision sits in one helper, the member's
   target stays the relative path our own patch already writes, and the count keeps living in the
   final's last four digits, so no part of the newer fork's count model came along.
2. Whether pinning survives Android moving the app between cpusets on this tablet, and whether the
   guest still sees every CPU; the device check decides.
3. Whether the smaller ideas leave a gap large enough to justify the fast lane at all.

## Surface

| Layer | Files |
|---|---|
| the binary | `tools/proot/patches/*.patch`, `tools/proot/Dockerfile` |
| the app's use of it | `app/src/main/java/com/jupydroid/app/data/space/ProotCommand.kt`, `SpaceDirs.kt` |
| the bench | `scripts/proot_bench.py`, `scripts/proot-bench-case.sh`, `scripts/proot_bench_test.py` |
| the kill probe | `scripts/proot_orphan_probe.py`, `scripts/proot-orphan-probe.sh`, `scripts/proot_orphan_probe_test.py` |
| the affinity probe | `scripts/proot_affinity_probe.py`, `scripts/proot-affinity-probe.sh`, `scripts/proot_affinity_probe_test.py` |
| the in-app reading | `scripts/proot-affinity-driver.sh` (nproc and `os.sched_getaffinity(0)` in a Space, and where Android puts the Space's tree) |
| tests | the bench's unit tests; the device red/green each task records |

## Tasks

- [x] T1 — The bench and the shipped baseline: a tested `scripts/proot_bench.py` over variants under
  `/data/local/tmp/pb`, the five user cases, random interleave, five rounds, median and a bootstrap
  95 % CI, output hashes, thermal reading; two names for the shipped binary prove the interval
  contains 1.0. Red: the analysis tests fail before the functions exist; green: the baseline table.
- [x] T2 — `PTRACE_O_EXITKILL`: red on the tablet (a SIGKILLed proot leaves a spinning tracee), green
  with the option; no speed regression in T1's cases. `fix(space): …`.
- [x] T3 — `PROOT_L2S_DIR` with the file's inode as the first slot: red on the tablet against the
  shipped build - a guest directory showed 6 entries for the 2 names linked, `cp -al` answered 1,
  and every one of 2405 files behind a faked link sat beside it - green with `ProotCommand` naming
  `<root>/.l2s`: 2 entries, `cp -al` 0, 1200 `__init__.py` across 1200 directories linked, and the
  count read back as 5 - and inside the app, where Android spells one directory `/data/data` and
  `/data/user/0`, a member's target no longer compares the two (its red: `f ->
  ../../../../../../../../user/0/…`, `cp -al` answering 0 with a `cat` that answered "No such file
  or directory"). The extension took the shared directory without the newer fork's rewrite: one
  file, the last-four-digit count untouched. `fix(space): …`.
- [x] T4 — Tracer/tracee pinning: the reference's rule ported to the 5.4.0 tree, with its own
  `ITIMER_REAL` wake-up because 5.4.0 has no timer. Verified by `scripts/proot_affinity_probe.py`
  on `SM-X216B`: against the shipped build, proot sat on CPU 7 in 0 of 26 busy samples and no tracee
  joined it; with the patch, proot sat there in 22 of 22, a tracee joined it, left it for the last
  14 of 22 samples while it computed, the guest still read CPUs 0-7, and a guest's own
  `sched_setaffinity` stuck. A/B against the shipped build (`after`,`pinned`, 5 rounds, seed 3,
  every output hash equal, 130048 millidegrees and no throttled run): warm boot 1.179
  (1.165–1.303), kernel first reply 1.223 (1.153–1.507), `import pandas` 1.126 (1.045–1.164), pip
  wheel 1.242 (1.196–1.301), `ls -lR` 4.246 (3.439–4.288), and the `parallel-hash` guard 0.962
  (0.893–1.000) — not proven slower. In a Space, with the shipped build, a process the pinning
  had caught read `nproc` 8 and `os.sched_getaffinity(0)` `0,1,2,3,4,5,6,7`; the same reading from
  the same patch with its `sched_getaffinity` rewrite removed read 1 and `7`, so the rewrite is
  what keeps the guest whole. Android does move the Space's tree: foreground `cpus=7` for the
  tracer, background `/background cpus=0-5` for the app and every proot process, and `cpus=7`
  again for the tracer three seconds after the app came back. `perf(space): …`.
- [x] T5 — The fast lane, decided by measurement: build the reference's design only if T2–T4 leave
  a user-visible gap, and weigh its state and permissions; a rejection is a measured verdict.
  Measured on `SM-X216B` against the shipped build (`scripts/proot-fastpath-ceiling.sh`, 5 rounds,
  seed 0, every output hash equal, 130,048 millidegrees and no throttled run): a trapped call costs
  **104 µs** (`stat-loop`, 5,000 `os.stat` inside the guest), and the counting build reports the
  calls each case traps — 11,674 warm boot, 8,550 kernel first reply, 2,903 `import pandas`, 3,399
  pip wheel, 29,822 `ls -lR`. If every one were answered locally, the bound is **1.280 / 1.464 /
  1.265 / 1.303 / 8.411**, and the gate fixed before the tablet was read (1.30 on a case a person
  waits for) is cleared by the kernel's first reply and the pip wheel. The design is therefore
  **justified**, and its prototype is split below rather than applied in one piece: the bound is an
  upper one (only libc-mediated calls are reachable), so T5d's delivered A/B still decides.
- [ ] T5a — The handshake and the untraced gate: proot hands the preloaded library its rootfs, its
  bindings, its fake ids and its own idea of the working directory, and the seccomp filter lets one
  fixed syscall instruction in that library pass untraced. Red: a call through the stub reaches the
  kernel with a path proot never translated; green: it is answered and every other call still
  stops. Measured by the `stat-loop` case through the lane against the shipped build.
- [ ] T5b — The state file and the calls that only read: `stat`/`lstat`/`newfstatat`/`statx`/`access`/
  `readlink` answered from the library, with proot counting everything that makes what the library
  remembers stale — a symlink, a rename, `chdir`, a change of fake ids, of the root or of a binding.
  Red: a remembered entry answers a path a rename has moved; green: the change is counted and the
  call goes to proot.
- [ ] T5c — Read-only `open`, `fstat` and `close`, and the forced-permission restore: as the guest's
  root proot forces a mode on what a path walks through and restores it at the tracee's next event,
  which the lane can push many calls later. Red: an `fstat` right after opening a 444 file reads the
  forced mode; green: the mode is restored at that syscall's exit.
- [ ] T5d — The differential fuzzer and the delivered A/B: the reference's `statdiff`/`fuzz` shape
  over a real tree (every path, asked through the library and through proot, must agree), then the
  five cases and `stat-loop` against the shipped build. **A delivered gain under the 1.30 gate on
  every person-facing case rejects the lane**, and the ADR records that verdict instead.
- [x] T6 — The ADR ([ADR-0221](../adr/0221-a-spaces-guest-runs-on-the-proot-we-build-changed-where-its-own-measurements-say-so.md)):
  each idea's measured gain, cost, risk and adopted/rejected verdict; then `JD-144`'s baseline re-read
  on the adopted build. Read on `SM-X216B` with this build installed: five warm starts of base at
  **6,580 / 7,220 / 6,627 / 6,911 / 7,074 ms, median 6.911 s** (`scripts/warm-start-driver.sh`),
  against the 8.846 s that item recorded before these changes; the server's log from the same session
  names persona-manager's 0.611 s import, the MCP server's start and the first answered `api/status`.

## Out of scope

Moving to Termux's proot or another fork; changing the proot version; the fast lane if T1–T4 leave
no gap; any screen or terminal change (those are `JD-144`, `JD-160` and their items).
