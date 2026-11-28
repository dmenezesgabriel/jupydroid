# ADR-0180 — POSIX named objects live as files in /dev/shm and publish by renameat2, not link

Status: accepted
Date: 2026-11-28

## Context

POSIX `shm_open`/`sem_open` name their objects as files under `/dev/shm`, which Android's
`/dev` does not carry. `SpaceDirs.devShm` is provisioned with the Space's other writable
dirs and every proot argv binds it over the guest's `/dev/shm` — so the directory exists and
is a real filesystem, but the publish step inside each libc's `sem_open` still fails, for a
reason that was measured rather than assumed:

- Android's app-domain policy denies `link()` to an app uid even between two files in its
  own directory: on SM-X216B, `link()` between two files under the bound `/dev/shm` returns
  EACCES while `open`, `rename` and `unlink` all succeed — the same denial
  `proc_fd_shim.c` measured for apk-tools' linkat publish.
- `renameat2(AT_FDCWD, tmp, AT_FDCWD, name, RENAME_NOREPLACE)` is permitted by the same
  policy on the same device and returns EEXIST correctly — the atomic create-or-fail
  primitive `link()` was standing in for.
- Interposing `link()` cannot reach the call that fails: `readelf` on the shipped musl
  lists no JUMP_SLOT for `link` — `sem_open` calls it intra-libc, directly. glibc 2.41's
  `__link` is likewise `libc_hidden`. A preload interposing `link()` made `os.link` work
  while `multiprocessing.Lock()` kept dying — the measured proof the symbol interposed
  must be `sem_open` itself.
- The PRD's statfs premise was stale: glibc 2.41's `__shm_get_name` is pure path mapping
  and `shm_open`/`shm_unlink`/`sem_unlink` are plain file ops. Measured on the device,
  glibc `shm_open` works over the bound dir and only `sem_open` returns EACCES — the same
  `link()` publish, not a tmpfs check.
- Both libcs' `sem_close` must be interposed with `munmap`: musl's walks a `semtab` our
  mappings are never in (NULL deref or out-of-bounds), glibc's fails EINVAL on a mapping
  its tsearch tree never saw.

## Decision drivers

- The mechanism answers the primitive the platform actually denies — the publish — once,
  not every caller of `sem_open`.
- Each shim reruns its own libc's algorithm verbatim, so name mapping, retries, and error
  codes are the ones callers already read — nothing reimplemented means nothing to keep in
  step as the libc's internals shift.
- No preload may enter a glibc process if it is musl-linked
  ([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)'s refusal
  split) — the answer is a *glibc-linked* preload carrying the same POSIX semantics, not a
  breach of the split.
- A wrong-semantics fix is worse than an honest failure: a `link()` interposer whose
  fallback is a move would silently destroy the source of a real hardlink caller.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Per-libc `sem_open`/`sem_close` interposer, the libc's own algorithm, `renameat2(NOREPLACE)` publish | Answers the measured denial exactly; musl and glibc each keep their own naming, retries and errno shape | Two near-identical sources — the duplication is deliberate, since each replicates a different upstream algorithm |
| Interpose `link()`/`linkat()` alone | One shim for both libcs | Measured dead: the failing call is intra-libc, not PLT-reachable; and a move-fallback would corrupt real hardlink callers |
| Full `shm_open`/`shm_unlink`/`sem_unlink` interposition (the libandroid-shmem shape) | Self-contained | Interposes symbols that measured *working* — a shim covering what isn't broken is complexity with no denial behind it |
| `fstatfs` lie reporting `/dev/shm` as tmpfs | Small | Answers a check glibc 2.41 does not perform — a fix for a premise the source disproves |
| Per-app dodge (gradio's `flagging_callback`) | Exists today | Leaves `multiprocessing` broken for every other package and every cell |

## Decision

Each libc gets a `libshm_sem_shim.so` interposing exactly `sem_open` and `sem_close` —
musl's at `tools/rootfs/shm_sem_shim.c` in the rootfs image, glibc's at
`tools/rootfs/gnu/shm_sem_shim.c` in the gnu payload. Each reruns its libc's own `sem_open`
algorithm with `renameat2(RENAME_NOREPLACE)` where `link()` stood, and drops the libc's
in-process dedup table in favour of one mapping per open — which is what makes
`sem_close`-as-`munmap` balanced. `shm_open`, `shm_unlink` and `sem_unlink` are not
interposed: they work natively over the bound dir on both libcs, measured.

The preloads reach their processes per libc: the musl image's `PRELOADS` list names the
musl shim for every Space process, and the gnu half of the env split names the glibc one —
`SpaceKernelSpec.gnuKernelEnv` resolves `LD_PRELOAD` to the shim only where the payload
carries it, the same rule `jupydroid-env.sh`'s `gnu_ld_preload` applies, so a spec never
names a preload the image lacks (the glibc loader warns on every exec over a missing one).
This amends [ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)'s
"no preload enters a glibc process" to: no *musl-linked* preload enters a glibc process.

## Consequences

- `multiprocessing.Lock()`, `Queue`, `shared_memory` and their consumers — gradio's
  verbatim `launch()` among them — work in both interpreters, verified on SM-X216B.
- A published name is a real file in `files/spaces/<id>/dev-shm/`: `sem_unlink`/`shm_unlink`
  remove it, and a Space that dies mid-hold leaks a file a later `O_CREAT|O_EXCL` would
  refuse — the same behaviour POSIX exposes on Linux, so callers' own cleanup paths apply.
- Semaphores deduplicate per *open*, not per name: two opens of one name in one process get
  two mappings of one file, still the same underlying object — POSIX permits it, and
  close-per-open stays balanced.
