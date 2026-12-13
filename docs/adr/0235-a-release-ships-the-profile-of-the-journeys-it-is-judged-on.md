# ADR-0235 — A release ships the profile of the journeys it is judged on

Status: accepted
Date: 2026-12-12

## Context

A cold launch and the notebook frames it leads into were slow from the first run after an install
(`GAP-241`: a 388 ms median of five cold launches, 90.91 % janky run-frame rendering), and part of
what a first run pays is ART interpreting code it has no profile for. A baseline profile
(`baseline.prof`) is the platform's answer: a list of methods the app runs, compiled ahead of time
at install, which ART honours on Android 9 (API 28) and later
(https://developer.android.com/topic/performance/baselineprofiles/overview). `minSdk` is 32
(`app/build.gradle.kts`), and the app already carries `androidx.profileinstaller` through Compose -
measured on the tablet, a sideloaded install compiles nothing until that library stages the profile
(see *What the tablet did with it*).

The release already carried a profile, but only the libraries' half. AGP compiles a release's
`assets/dexopt/baseline.prof` from the rules the dependencies declare plus the app's own rules in
`app/src/main/baseline-prof.txt` (`VariantSources.getArtProfile`). No such file was tracked, so the
release that `profgen dumpProfile` read carried **8,070 rules over 380 classes, one of them the
app's** (`Lcom/jupydroid/app/data/space/ArchiveSource;`) - none for the launch, the Spaces home or
the notebook. The app's own code was the code being interpreted.

Capturing rules needs a build that is neither R8-optimized nor debuggable
(https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure): rules
record source symbols, which R8 rewrites for the obfuscated release, and a debuggable build records
the debug paths StrictMode arms on the frame path. The app had neither such a variant nor a way to
regenerate the file.

## Decision drivers

- The profile must describe **the journeys the item is judged on** - the cold launch, the 30-cell
  notebook, its scroll and both edits - because those are the frames the measurements read.
- Regeneration must be a command a person can rerun on the tablet, with the artifact in the tree.
- No new dependency: the module's dependencies are locked STRICT and verified by sha256
  (ADR-0123), and every addition there is a cold-cache lock and verification rewrite.
- The capture build must not ship, and must install over a developer build without an uninstall -
  the tablet's Spaces are the user's data.
- A release whose profile fell back to the libraries' half must fail a gate, not quietly regress.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `androidx.baselineprofile` plugin + a `:baselineprofile` `com.android.test` module | One command regenerates, and the journey is a JUnit test | Pulls `androidx.benchmark` and UI Automator into the STRICT + sha256 lock tree, adds a module the gate must classify, and needs the cold-cache writing pass for a journey the repo already has as adb helpers |
| Hand-written rules in `src/main/baseline-prof.txt` | No build change | A guess about which methods run, which is what the measurement exists to avoid |
| **The platform's manual capture, driven by the repo's own journey driver (chosen)** | No dependency, no module, and the profile is captured from the same runs the item measures | Regeneration needs the tablet attached, and the capture build is one more variant to keep |

## Decision

**A `profileable` variant, one script, and a committed profile.**

- `app/build.gradle.kts` declares `profileable`: `initWith(release)` with R8 off, resources not
  shrunk, `isDebuggable = false`, `isProfileable = true` and the **debug** key, so it installs over
  a developer build without an uninstall. `matchingFallbacks = listOf("release")` links the
  extension modules' release variants rather than declaring a third build type in each library.
  It never ships: only `release` is published, and `scripts/check_shipped_apk.py` refuses a release
  with its dex or resource table.
- `scripts/collect-baseline-profile.sh` installs that APK on the tablet, sends Profile Installer
  its `SKIP_FILE` operation (Compose pulls the library in; left alone it would install the
  previous profile on first launch), clears the reference and current profiles
  (`pm art clear-app-profiles`) and compiles the package back to `verify`, then runs
  `scripts/footprint-notebook-driver.sh` once - the cold launch, the notebook, its scroll, the
  image-cell and text-cell edits, and a run - and writes what `pm dump-profiles
  --dump-classes-and-methods` reads into `app/src/main/baseline-prof.txt`. It deletes the skip
  marker on the way out, so a later install is not denied its profile.
- AGP compiles the file with the libraries' rules into `assets/dexopt/baseline.prof`, and R8
  rewrites the rules to the release's obfuscated names (AGP 8.2+ does this by default;
  https://developer.android.com/topic/performance/baselineprofiles/overview).
- Two gates hold it: `scripts/check_baseline_profile.py` refuses a committed profile that is not
  this app's capture (a line that is not a rule, no rule for `Lcom/jupydroid/app/MainActivity;`, or
  fewer app rules than the capture carries), and `scripts/check_shipped_apk.py` refuses a release
  whose compiled profile is under the size the app's own rules add.

### What was generated, and what it changed

The capture on `SM-X216B` (Android 16, SDK 36) ran the journey once and the runtime's dump carried
**33,853 lines** in the first run. Reduced to the rules a baseline profile holds, the artifact is
**33,715 rules over 7,680 classes, 6,375 of them the app's own** (`Lcom/jupydroid/`) in the run that
wrote the committed file, where the release before it carried 8,070 rules and one app class.

Two shapes in the dump are not rules, and `profgen bin` - the compiler behind AGP's
`assets/dexopt/baseline.prof` - compiled each to nothing without a word, so the normaliser drops
them:

- **An inline-cache annotation** after a method's signature (`…->onCreate(Landroid/os/Bundle;)V+]Lkotlin/Unit;…`),
  which 340 lines carried. It exists for profile aggregation; the same rule without it compiles, and
  with it measured an empty 25-byte profile.
- **An array class** in the dump's class section (`[Landroidx/compose/animation/EnterExitState;`);
  105 of them. A baseline profile has no method to compile from an array type; the same file
  without them compiled.

What the release then carried is in the release's own APK, not in a claim about it: AGP compiled the
app's file together with the libraries' rules into **12,975 B** of `assets/dexopt/baseline.prof`
(metadata 1,715 B, well under the platform's 1.5 MB ceiling), and R8 rewrote the rules to the
release's names. `profgen dumpProfile` over that APK reads **19,969 rules over 4,623 classes, 6,334
of them the app's**, `Lcom/jupydroid/app/MainActivity;` among them with 33 rules - the class the
launch starts in, which the library-only profile could not name.

### What the tablet did with it

Measured on `SM-X216B`, and it corrects what the item assumed about delivery:

- **A sideloaded install does not compile an embedded profile.** `adb install` of the signed,
  non-debuggable release left `dumpsys package dexopt` reading `run-from-apk [reason=unknown]`,
  and `cmd package compile -m speed-profile` immediately after read `verify` - ART's documented
  fallback when no profile is present. The install-time compile Play performs comes from the dex
  metadata it builds from the profile an APK carries; the APK's own `assets/dexopt/baseline.prof`
  is not read by `pm install`.
- **ProfileInstaller delivers it on a sideload.** The library is already in the APK (Compose pulls
  it), so no dependency was added: its `INSTALL_PROFILE` broadcast returned `result=1`,
  `cmd package compile -f -m speed-profile` then read `status=speed-profile`, and
  `pm dump-profiles --dump-classes-and-methods` over the installed package read **21,667 lines,
  6,334 of them the app's**, 33 for `MainActivity` - the profile the APK ships, in ART's store.
- **The install kept the tablet's data and ran.** The release cold-launched in `TotalTime` 438 ms
  (`WaitTime` 484) and drew the Spaces home with base's row intact.

### What holds it

`scripts/check_baseline_profile_test.py` pins the gate: the library-only profile is refused with
two findings, a profile of `MainActivity` rules at the floor passes, and a missing file fails.
`scripts/check_shipped_apk_test.py` pins the packaging half: an APK with no `baseline.prof`, or
one at the library-only 9,231 B, is named. The committed profile is itself the test that the
capture ran: `TheCommittedProfileTest` runs the gate over the tracked file.

## Consequences

- A release now ships code the app runs ahead of time, and a regression - the file deleted, the
  capture never run, AGP no longer reading it - fails a gate rather than passing as a slower
  release.
- The profile is a snapshot: the journeys' code paths are covered until the code moves. R8 drops
  rules that match nothing, so a stale rule costs the compiled profile's size, not correctness;
  regenerating is `scripts/collect-baseline-profile.sh` on the tablet and a release build.
- A re-capture starts from a build that already carries the previous capture's rules. The script
  clears the profiles and compiles to `verify` first, so the journey records its own run; the
  previous rules cannot change which methods this journey executes.
- The startup-profile half (DEX layout, `startup-prof.txt`) is deliberately not captured here: it
  changes what ART lays out, and the item's before-and-after numbers are judged on one change. It
  is a candidate for its own measurement.
