# ADR-0221 — A Space's guest runs on the proot we build, changed where its own measurements say so

Status: accepted
Date: 2026-12-10

## Context

A Space's every process runs under the proot this repository builds: proot-me 5.4.0 with Alpine's
six patches and this project's own (`tools/proot/build.sh`, `tools/proot/Dockerfile`). The app execs
it from `nativeLibraryDir` with `--link2symlink` and `-0`, inside the Space's own environment
(`app/src/main/java/com/jupydroid/app/data/space/ProotCommand.kt`), so every kernel start, every
terminal command and every cell's subprocess pays proot's costs: each syscall it intercepts is a
round trip between tracee and tracer, and Android ends a single process of an app with SIGKILL
(phantom-process trimming, the OOM killer) without running proot's own exit path.

`omalauncher@6b30eec9a1ce85c5ef17422e71858267191f9608` had already solved four of these problems for
its own proot (a Termux fork): kill tracees with the tracer, keep the files behind faked hard links
in one directory, pin the tracer and its syscall-heavy tracees to one CPU, and answer the common
path calls from a preloaded library. Its patches carry their measurements in their commit messages,
and its `scripts/proot-bench/README.md` documents the bench that produced them. Those patches are
GPL like proot, and `tools/proot/SOURCE_OFFER.md` names the tarball, the patches and this project's
own additions.

The question this ADR settles is not whether to take that work, but **which of it our own
measurements justify**, on our fork, our tablet and our cases. A different fork with different
plumbing means a design to study, not a patch to apply; and a faster device than ours would hide
how much an intercepted call costs here.

## Decision drivers

- The waits a person meets in a Space, in the order they meet them: a Run's warm boot, a kernel's
  first reply, `import pandas`, a pip install; `ls -lR` over a site tree is the diagnostic for
  file-heavy work, not a wait anyone sits through.
- Nothing adopted on a ratio copied from another device: a change lands only when this tablet's
  A/B interval clears 1.0, or, for the one idea that is a reliability fix, when its own red
  reproduces here and its green removes it.
- The guest's view must not change: `nproc` and `sched_getaffinity` still read every CPU, a faked
  hard link still lists alone, and a killed tracer still ends its processes.
- Every change is one place (proot's own option list, its own extension, its own tracer), not a
  policy in the app or a filter over what the guest sees.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep the shipped 5.4.0 unchanged | Zero risk; nothing re-proved | A SIGKILLed proot leaves its guest running untraced; 2,405 files sit beside their links; one intercepted call costs ~153 µs unpinned |
| Move to Termux's proot or another fork | Newer machinery, the reference patches apply as written | A different tree, and every seccomp, link and SIGSYS change this app made has to be re-proved; the app's execution model depends on those |
| Keep our tree, take the reference's designs one at a time, measured here | Each change lands on its own red and its own A/B; the rest is untouched | Four ports, each re-derived for 5.4.0 rather than applied |

## Decision

**Keep proot 5.4.0 and add the reference's four designs to it, one measured change per commit:**
`PTRACE_O_EXITKILL`, `PROOT_L2S_DIR` with the inode as a name's first slot, tracer/tracee pinning,
and — the fourth measured below — the fast lane.

### What each change measured

**1. `PTRACE_O_EXITKILL` — adopted.** 5.4.0 sets no such option, so only proot's own atexit sweep
and its SIGSEGV/SIGABRT handlers end a Space; Android's SIGKILL runs neither. Red, on `SM-X216B`
against the shipped build (`scripts/proot_orphan_probe.py`): a SIGKILLed proot left both tracees
alive, the shell spinning at 88.4 % of a core in `wait4()` and its child a zombie. Green with the
option in both of 5.4.0's ptrace option lists (`tools/proot/patches/exitkill.patch`), four runs, no
leftover. No case slowed: every A/B interval contained 1.0.

**2. `PROOT_L2S_DIR` with the inode's slot — adopted.** Beside each member, the file behind a faked
hard link was a second guest-visible entry, and a tool that links a tree entry by entry linked it
too: `cp -al` answered 1 and the file grew a group no member named. Our red, 2,405 such files beside
their members, `cp -al` 1; the directory alone leaves 2,002 behind one 999-slot namespace that 1,200
`__init__.py` exhaust, so the first slot is the member's own inode: 1,200 links created, `cp -al` 0,
the count still in the final name's last four digits
(`tools/proot/patches/link2symlink-l2s-dir.patch`). Inside the app, one Android directory spelled
`/data/data/…` and `/data/user/0/…` made every member point eight `..` above a path no guest
resolves; both sides of the comparison are now resolved before they are compared.

**3. Tracer/tracee pinning — adopted.** One intercepted `stat()` cost 153 µs unpinned and 104 µs
pinned on this tablet, because a stop on another CPU wakes an idle core. proot now sits on the
highest-capacity CPU, a tracee that stops after short runs joins it, one that computes is released,
and both are re-pinned every 250 ms because Android moves the app's processes between cpusets
(`tools/proot/patches/affinity-pin-syscall-heavy-tracees.patch`). The guest still reads CPUs 0-7:
`sched_getaffinity` is rewritten to the device's own set, and a guest's own `setaffinity` is left
alone. A/B against the shipped build, five rounds, seed 3, every output hash equal, 130,048
millidegrees and no throttled run: warm boot **1.179** (1.165-1.303), kernel first reply **1.223**
(1.153-1.507), `import pandas` **1.126** (1.045-1.164), pip wheel **1.242** (1.196-1.301), `ls -lR`
**4.246** (3.439-4.288), and the CPU-bound guard `parallel-hash` 0.962 (0.893-1.000) — not proven
slower.

**4. The fast lane — adopted, its bound measured before it is built.** The reference's library
answers stat, statx, access/readlink and read-only opens itself, with a state file every proot on
one rootfs must maintain and a forced-permission restore at each such syscall's exit. On this tablet
a trapped call costs **104 µs** (`stat-loop`: 5,000 `os.stat` inside one guest, its interpreter's
start excluded), and a counting build — `scripts/proot-syscall-count.patch`, a measurement-only
patch that is never part of `tools/proot/patches` — reports the calls each case traps: **11,674** in
the warm boot, **8,550** in a kernel's first reply, **2,903** in `import pandas`, **3,399** in the
pip wheel and **29,822** in `ls -lR`. If *every* trapped call were answered locally, each case's
bound is **1.280 / 1.464 /
1.265 / 1.303 / 8.411**. The gate was fixed before the tablet was read: the design earns a
prototype only where a case a person waits for clears 1.30, because the bound is an upper one — the
library reaches only calls libc itself makes, while ld.so's own lookups, static programs and calls
libc makes inside itself stay trapped. The kernel's first reply (**1.464**) and the pip wheel
(**1.303**) clear it, so the design is **adopted** and built in the four measured steps its own
shape requires: the handshake and the untraced-instruction filter rule, the read-only calls with
the state that keeps them honest, the read-only opens with the permission restore, then the
differential fuzzer and the delivered A/B. That last step still decides: a delivered gain under
1.30 on every case a person waits for rejects the lane, and its cost is knowingly accepted meanwhile
— ~1,000 lines of C preloaded into every guest process, a mapped state file whose staleness the
library must count (emulated `chdir`, symlinks, renames, fake ids, root and bindings), and an
exit-stage stop wherever proot has forced a permission. The reference, which built it, delivers
python imports **1.07x** and `ls -lR` **1.8x** on a device whose call costs 34 µs; the same call
density at this tablet's 104 µs is where these bounds come from, and the ceiling is not a promise.

## Consequences

On the build these three patches make, `SM-X216B` ran base's warm boot five times and read the app's
own `starting jupyter_server for Space base` → `jupyter_server listening on` pair at **6,580 / 7,220 /
6,627 / 6,911 / 7,074 ms, median 6.911 s** (`scripts/warm-start-driver.sh`, one Stop and one Run per
flow run, the installed build's `libproot.so` recorded beside the captures) — against the 8.395-9.029 s
the same pair read before them, and the baseline the next change to that boot is judged against. The
server's own log from the same session names what is left: `jupyter_ai_persona_manager` imports in
0.611 s, `jupyter_server_mcp` starts its server at +3.6 s, FastMCP still prints `Update available:
4.2.8`, and the first `api/status` is answered 0.44 s after that.

Easy: a Space's guest ends with its tracer; a tool that links a tree entry by entry installs; the
waits the reference named are 1.13-1.22 faster on this tablet, `ls -lR` 4.2x; and the fast lane's
work starts from a measured bound instead of a hope.

Hard, and knowingly: every adopted patch is a patch to proot, so it lives in the source offer and
must be re-derived when the version moves; `--link2symlink`'s `PROOT_L2S_DIR` is now part of the
app's command line, so a Space whose `.l2s` is deleted loses the files behind its links; pinning
means a guest cannot pick its own CPU and re-pins every 250 ms; and a future reader will be tempted
to "simplify" `sched_getaffinity`'s rewrite or the two ptrace option lists — both are there to keep
the guest whole and to make the kernel's guarantee hold on every path, and removing either breaks a
measured behaviour.
