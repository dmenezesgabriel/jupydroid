# ADR-0239 — The gnu payload drops libpython, which its interpreter embeds

Status: accepted
Date: 2026-12-27

## Context

The gnu payload shipped `opt/gnu/python/lib/libpython3.12.so.1.0` (20,536,936 B) and its symlink
`libpython3.12.so` beside a 69,688 B `libpython3.so` shim that `DT_NEEDED`s it. The payload's
`python3.12` binary is built `--enable-static-libpython-for-interpreter` and statically embeds
CPython: its `DT_NEEDED` names only glibc, libm and libc.

Measured over the shipped payload's 54 ELFs with `readelf -d`:

- no ELF in `opt/gnu`, `usr/lib/aarch64-linux-gnu`, `lib/` or the payload's site tree has
  `libpython3.12.so.1.0` in `DT_NEEDED`, except the unused `libpython3.so` shim itself;
- `python3.12` runs `sys`, `ipykernel`, `jupydroid_kernel`, `json`, `ssl` and `sqlite3` with the
  shared library and its two companions hidden (measured on the tablet and in a trimmed payload);
- the manylinux aarch64 wheels for numpy 2.5.5 and pandas 3.1.2 (`cp312`) carry 20 and 45 shared
  objects, none with libpython in `DT_NEEDED` — CPython extensions resolve the interpreter's
  symbols from the running process;
- opencode 1.19.3 (`opencode-linux-arm64-musl`) is a musl ELF needing only libstdc++, libc.musl and
  libgcc_s, and contains no `libpython` string;
- `python3-config --libs` and `--ldflags` emit `-lpthread -ldl -lutil -lm`, no libpython, which is
  what extension builds use. `--embed` and `python-3.12-embed.pc` still print `-lpython3.12`, for
  embedding CPython in a C program; the payload ships no compiler and no Space feature embeds it.

The musl image's own `usr/lib/libpython3.12.so.1.0` is different: its `python3.12` interpreter lists
it in `DT_NEEDED`, so it stays.

## Decision

**`scripts/strip_rootfs_payload.py` drops every `libpython*.so*` under `opt/gnu/python/lib/` when it
rewrites the gnu payload, `tools/rootfs/gnu/Dockerfile` removes them from the image build as well,
`scripts/check_rootfs_payload.py` refuses any `libpython` member under that directory as a seventh
gated class, and `BUNDLED_GNU_VERSION` moves 4 → 5 so every Space re-extracts the smaller payload.**

The rule is path-scoped to the gnu payload and never matches `usr/lib/libpython3.12.so.1.0` in the
musl image. The strip filter and the payload gate share one `drop_reason` rule, as the other
classes do. The embed metadata (`--embed`, `python-3.12-embed.pc`) stays as CPython built it; it is
not a path any shipped tool or Space feature uses, and no compiler ships in either payload.

## Consequences

- The gnu payload loses 20,606,624 B of shared library bytes plus one symlink: about 3.4 % of the
  overlay and every additional Space's copy (or the one shared store now that ADR-0238 owns it).
- An existing Space picks the smaller payload up on its next start under the version bump.
- A Space that installs a glibc C compiler and an embedder against `python3.12-config --embed` would
  fail to link `-lpython3.12`; extension modules and all shipped wheels are unaffected.
- `tools/rootfs/build-gnu.sh` builds the smaller blob, and the release payload gate refuses a blob
  that regains the library.
