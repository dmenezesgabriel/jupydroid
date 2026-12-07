# ADR-0200 — The release dex is R8's, and the app's own names survive it

Status: accepted
Date: 2026-12-06

## Context

The release APK shipped its classes unminified: `isMinifyEnabled = false` and no
`app/proguard-rules.pro`, measured by `scripts/read_apk_payload.py` at **54,626,916 B of dex in four
files** and **885,746 B of resources**, beside 165.2 MB of rootfs assets (`GAP-223`). A person
downloads that APK; the assets are what the product is, and the rest was weight the build had not
been asked to remove.

Two facts about this app decide what R8 may do:

- **Its only crash report is its own.** `ErrorLogUncaughtExceptionHandler`
  (`app/src/main/java/com/jupydroid/app/data/crash/`) records an uncaught throwable's
  `javaClass.name` and `stackTraceToString()` into `ErrorLogEntry`
  (`app/src/main/java/com/jupydroid/app/domain/model/ErrorLogEntry.kt`), and Settings → Diagnostics
  shows what it wrote. There is no crash reporter and nothing uploads
  `app/build/outputs/mapping/release/mapping.txt`, so an obfuscated frame would reach the person
  reading the log as `a.b.c` with no way back.
- **No resource is reached by name.** Every name-based read in the app is an asset
  (`app/src/main/assets/`), which resource shrinking does not touch; `Res.getIdentifier` appears
  nowhere. Manifest components and the backup agent are kept by AGP's own `aapt_rules.txt`.

A release built with `isMinifyEnabled = false` is a *measurable* regression, which is what made the
gate possible: the artifact says what it carries.

## Decision

1. **R8 runs over the release**: `isMinifyEnabled = true`, `isShrinkResources = true`, with
   `proguard-android-optimize.txt` and `app/proguard-rules.pro` (`app/build.gradle.kts`).
2. **The app's own names survive, and so do source files and line numbers**:
   `-keepnames class com.jupydroid.** { *; }` and `-keepattributes SourceFile,LineNumberTable`. Shrinking
   and optimization still run over the app; only renaming is withheld, so a stack in the error log
   reads `EditorViewModel.kt:214` on the device.
3. **Library code is obfuscated.** It is the bulk of the dex, and its frames are the ones a reader
   can look up.
4. **`scripts/check_shipped_apk.py` refuses the artifact's size, not the build's settings**: a dex
   group over **20,000,000 B**, or a resource group over **700,000 B**, exits 1 naming the measured
   bytes, the ceiling and the flag whose absence produces it (`isMinifyEnabled`, `isShrinkResources`).
   The ceilings sit between the measured shrunk build and the unshrunk one, so the state they refuse
   is the one this repository shipped.
5. The gate also refuses an APK with **no** `classes.dex`, as it already refused an APK with no
   `lib/arm64-v8a`: both are a release that cannot run.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Full R8 obfuscation | the smallest dex | the on-device error log becomes unreadable; no mapping reaches a reader |
| `-dontobfuscate` | readable frames everywhere | libraries keep their names, which is most of the bytes |
| Gate on the build setting (`isMinifyEnabled` in `app/build.gradle.kts`) | catches the flag directly | a source-text gate, not a fact about what ships |
| Gate on R8's own outputs (`mapping.txt`, `usage.txt`) | categorical proof the shrinker ran | a property of the build directory, so an APK pulled off a device cannot be checked, and a stale file passes |
| A size ceiling on the APK's groups | the artifact's own fact, checkable on any APK, testable over synthetic payloads | a budget: it cannot tell *why* a dex grew |

The fifth was chosen. A ceiling is a regression budget, never a target, and the two numbers are
stated where the gate reads them, with the measurements that produced them beside them.

## Consequences

- Measured on `SM-X216B`'s release build: dex **54,626,916 → 6,631,284 B** in one file instead of
  four, resources **885,746 → 495,330 B**, the APK **221,652,696 → 173,261,130 B**. The payload is now
  95.4 % rootfs assets and 3.8 % dex.
- `mapping.txt` is 68,839,328 B in `app/build/outputs/mapping/release/` — a build output, not part
  of the artifact, and the only retrace a crash reader could have. Keeping the app's names is what
  makes it unnecessary for the frames the app itself writes.
- A dependency that ships no consumer ProGuard rules breaks at runtime under R8 rather than at
  build time. The release sweep on the tablet is what answers it, and it is the demo every packaging
  change owes.
- The dex ceiling is 3× the measured build: ordinary dependency growth fits, and a release whose R8
  pass was turned off (54,626,916 B) does not.
- The rootfs is 95 % of the download, so the next size work is the payload, not the dex — one
  delivery per Space, which stays two archives installed in one pass
  ([ADR-0202](0202-a-spaces-image-and-its-glibc-overlay-are-two-archives-and-one-install-pass.md)),
  and no debug symbols or vendored sources inside it (`GAP-224`).
- **A JNI library is a third thing R8 may not touch.** `com.github.luben:zstd-jni`'s decompressor
  looks its `srcPos`, `dstPos` and `nativePtr` fields up from C by name; R8 renamed them, and the
  failed lookup aborts the process rather than throwing. Nothing exercised that path until a payload
  version bump forced a re-extract on the release build — the sweep's Spaces already carried their
  image. `app/proguard-rules.pro` now keeps `com.github.luben.zstd.**`, the rule the library's own
  documentation asks for.
- **The language server is proven on the minified build, and needs no rule of its own.** Its client
  is Kotlin that the app calls directly (`app/src/main/java/com/jupydroid/app/data/space/StdioLanguageServer.kt`),
  not a name-based consumer like JNI or reflection, so shrinking may remove what nothing calls and
  the client still works: `scripts/shipped-release-sweep-driver.sh` runs
  `.maestro/language-completion.yaml` on the release install and requires `pylsp`'s own answer
  (`join(path, paths)` for `os.path.jo`) and the adapter's `lsp.start` line, measured with the
  stripped payload at rootfs 27.
