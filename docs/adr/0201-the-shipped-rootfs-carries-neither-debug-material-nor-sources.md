# ADR-0201 — The shipped rootfs carries neither debug material nor sources

Status: accepted
Date: 2026-12-06

## Context

The APK is 95 % rootfs, and the rootfs is a container image exported as one `.tzst` per interpreter:
104,154,930 B for the musl tree, 60,685,091 B for the gnu one. A Space runs that tree; it does not
build, debug or read sources from it. Four classes shipped anyway, measured with `tarfile` over the
blobs the release builds around (`GAP-224`):

- **Windows debug symbols**: six `*.pdb` in `debugpy`'s vendored `pydevd_attach_to_process`, 15.3 MB
  each in both blobs, for DLL injection no arm64 Android device performs.
- **Source maps**: 128 `*.map` in `nbdime`'s and `jupyter_server`'s web assets, 12.6 MB. A browser
  reads one only when its devtools ask; the app's WebView never does.
- **Vendored sources**: 18 `*.c`/`*.cpp` in the same `pydevd` (the generated C its Cython modules
  were compiled from), 6.0 MB.
- **Debug sections inside the binaries**: `*.debug_*` and `.symtab` in the payload's shared objects,
  and in the gnu payload's own CPython — `libpython3.12.so.1.0` and `python3.12` are built with
  symbols and measure 63 MB each, 42.5 MB of it debug material.

The gnu blob is where this dominated: its CPython is the Dockerfile's own build, with no strip step
anywhere on the path.

## Decision

1. **One filter, after the export**: `scripts/strip_rootfs_payload.py` rewrites the `.tzst` that
   `tools/rootfs/build.sh` and `build-gnu.sh` just wrote, before either records its manifest, so the
   hash and the byte count in that manifest describe the payload that ships.
2. **The file classes are a suffix, not a directory**: `*.pdb`, `*.map`, `*.c` and `*.cpp` go,
   wherever they are. A suffix cannot mistake `numpy`'s own `include/` - what a downstream extension
   compiles against - for sources-in-a-wheel, and every `*.h` stays.
3. **Binaries are stripped by binutils' own `strip --strip-unneeded`**, once per batch of the
   payload's aarch64 ELF members. It removes the DWARF trees, `.symtab` and `.strtab`, and keeps
   `.dynsym`, which is what the loader and `dlsym` read. The command is a parameter (`--strip`),
   defaulting to `strip`: the release runs on an arm64 runner where it is native, and an x86_64 host
   needs an `aarch64-linux-gnu-strip`, the way `build.sh` already documents the arm64 binfmt handler.
4. **What may not be removed** is stated with the rule: `*.h`, `*.pyi`, `*.pxd`, `*.a`, and the
   bytecode a wheel ships. A Space's type checker reads the stubs, a link step reads an archive, and
   `numpy.testing` is imported at runtime. A base Space ships `usr/include/python3.12/pyconfig.h` and
   no compiler, so a compile there begins with the toolchain a developer installs (`apk add gcc
   musl-dev python3-dev`), which is what the demo does.
5. **`scripts/check_rootfs_payload.py` is the gate, over the artifact**: it refuses a blob that still
   carries any of the four classes, naming the member and the class, and it imports the suffix rule
   from the filter rather than restating it. It runs in `.github/workflows/release.yml`'s `rootfs`
   job after both builds, before either blob reaches the APK, and on the installed APK's own assets in
   the release sweep.
6. **Both payload versions bump** (`BUNDLED_ROOTFS_VERSION` 26 → 27, `BUNDLED_GNU_VERSION` 3 → 4):
   a changed payload must reach an existing Space, and an update re-extracts one as ADR-0107 states.

## Options considered

| Option | Pro | Cons |
|---|---|---|
| Delete the files inside the Dockerfile | the image's one home | one layer per wheel, and a rebuilt blob is the only thing it fixes — a hand-built payload stays as it is |
| A post-export filter, one script for both blobs | one rule stated once, over the bytes that ship, and it works on a blob already built | a second decompress of each blob |
| Filter only `site-packages` | conservative | the gnu payload's debug weight is the interpreter itself, which is not in `site-packages` |
| Drop headers and stubs with the sources | smaller | a compiling `pip install` and a type checker stop working; the saving is ~0.15 MB compressed |
| Strip only the `.so` files | the measured class in the musl blob | the gnu blob's weight is `libpython3.12.so.1.0` and `python3.12`, and the classification would be a filename heuristic |
| Gate on the build's settings | catches a missing call | a source-text gate, not a fact about what ships |

The third was chosen, with the fourth and fifth rejected on the numbers above.

## Consequences

- Measured with `strip_rootfs_payload.py` over the blobs the release built: the musl rootfs
  **104,154,930 → 96,694,984 B** (152 files and 24,880,535 B of sections) and the gnu payload
  **60,685,091 → 43,071,809 B** (18 files and 86,843,550 B of sections). The decompressed trees go
  from 489,914,638 B and 280,763,828 B to 431,121,365 B and 172,722,595 B.
- `strip --strip-unneeded` is what makes the gnu half; the file classes are the musl half. A payload
  whose interpreter is built stripped in its Dockerfile would shrink at the source, and this filter
  would still refuse the classes.
- The tree a Space extracts is the same tree minus its debug material, so everything the demo runs —
  a cell on the gnu kernel, a shell, a debugger attach, a `pip install` that compiles — is the proof
  that nothing a Space needs was in it.
- A wheel that ships its C sources for a build-time reason (Cython `cimport`, `scipy`'s `.pxd`) keeps
  them unless the suffix is `*.c`/`*.cpp`. A future package whose `.c` a Space compiles against would
  be a `JD-NNN`, not a widening of this rule.
- The gate makes the class cheap to keep: a wheel bumped into the payload carrying a `.pdb` fails the
  release rather than growing it silently.
