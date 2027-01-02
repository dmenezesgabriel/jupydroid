# Jupydroid — Architecture

An [arc42](https://arc42.org/overview) description of the system. Sections 5, 6 and 8 are large
enough to live in their own files under `architecture/`.

This document and everything under [`adr/`](adr/) are **durable**: they describe decisions and
non-trivial knowledge, and they hold true with `reference/` absent from disk — which, in every clone,
it is. Ephemeral work lives in [`backlog.md`](backlog.md) and `prd/` and is deleted when it ships; see
[ADR-0001](adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md).

| Section | Where |
|---|---|
| 1–4, 7, 9–11 | this file |
| 5 Building block view | [`architecture/building-blocks.md`](architecture/building-blocks.md) |
| 6 Runtime view | [`architecture/runtime-views.md`](architecture/runtime-views.md) |
| 8 Crosscutting concepts, 12 Glossary | [`architecture/cross-cutting.md`](architecture/cross-cutting.md) |

---

## 1. Introduction and goals

Jupydroid is an **offline JupyterLab client for Android that runs the real stack on the device**:
stock `jupyter_server` and `ipykernel` in a bundled musl (Alpine) rootfs on loopback, driven by a
Compose-native UI. No remote server, ever.

A user opens a notebook, taps Run, and a real CPython kernel executes the cell on the tablet. The
same filesystem is the kernel's `HOME`, the server's `--ServerApp.root_dir` and the app's workspace,
so nothing has to be synchronised.

**Parity is not a matter of taste.** JupyterLab's `packages/notebook-extension/src/index.ts` declares
102 command ids, 99 of them `notebook:*`; `filebrowser-extension` 38, `console-extension` 21,
`terminal-extension` 11, `documentsearch-extension` 6, `toc-extension` 5. Those lists are the
specification. A behaviour that cannot be reached on a phone is **adapted, never invented**, and the
adaptation is written down beside what it departs from.

Those counts are **produced**, and asserted rather than trusted:

```sh
python3 scripts/read_reference_commands.py --all
python3 -m unittest discover -s scripts -p 'read_reference_commands_test.py'   # PinnedSurfaceTest
```

Every number above holds at the SHA `README.md` pins, and `PinnedSurfaceTest` fails if a bumped pin
changes one — because a count is only a fact together with the pattern that produced it, and two
reasonable patterns for a command-id constant differ here by seven real ids
([ADR-0067](adr/0067-a-parity-ledger-stores-verdicts-and-produces-its-counts.md)). These numbers
were each nine and three lower until the pattern was made to read a declaration the reference's own
formatter wrapped onto a second line; the test that holds them now is the one that would have caught
it, which is the point of having one. What we have of
that surface, and why each difference exists, is
[`research/parity-ledger.md`](research/parity-ledger.md).

### Quality goals

| Goal | What it means here |
|---|---|
| **Fidelity** | The real `jupyter_server` and the real `ipykernel`, not a re-implementation. What the notebook shows is what the kernel actually sent |
| **Offline** | The whole product runs on the device. No account, no service, no network dependency for anything but installing a package |
| **Parity** | JupyterLab's behaviour and VS Code's presentation, adapted to touch — with every adaptation stated |
| **Mobile-native** | A Compose UI that is a phone and tablet app, not a webview of a desktop one. Every tap target reserves 48dp |
| **Openness of the format** | nbformat is an open format, so a writer that rebuilds a notebook is a shredder. Unknown fields round-trip verbatim |

### Out of scope

Listed so nobody re-derives them, with no commitment to build them: the remaining file viewers
JupyterLab ships (`csvviewer`, `imageviewer`, `htmlviewer`, `markdownviewer`, `json-extension`,
`pdf-extension`, `vega5`, `mermaid`, `mathjax`); `metadataform` / `celltags`; `workspaces`;
`logconsole`; and multi-kernel support beyond Python, until a second kernel is worth installing into
a Space.

A remote-server mode is not deferred — it is refused. It would make every constraint in
[§8.1](architecture/cross-cutting.md) optional and the product a different one.

## 2. Constraints

### Technical

- **Nothing under `filesDir` can be executed.** Only proot and its loader ship in `jniLibs/<abi>/`
  and reach `nativeLibraryDir`, the one place execution is permitted; every Space process then runs
  under proot with the Space's own directory as `/`, so the image execs itself. This is the
  constraint the whole runtime is shaped by — [§8.1](architecture/cross-cutting.md). It forbids
  chroot, `LD_PRELOAD` exec interceptors, a targetSdk downgrade, and the NDK.
- **arm64 only, at runtime.** Only arm64 ships a rootfs; on x86_64 the app falls back to
  `FakeKernelGateway`, which echoes a cell's source back as its output. Anything that runs a cell is
  verified on the arm64 tablet.
- **Kotlin + Jetpack Compose**, `com.jupydroid.app`, AGP 9, compileSdk 37, minSdk 32, targetSdk 36.
- **Single `:app` module**, manual DI through `di/AppContainer`. No DI framework.
- **Domain is pure Kotlin**, zero `android.*` — enforced by `ArchitectureGuardTest`.
- **Nothing is compiled from source at build time**; the rootfs and the four ELFs are prebuilt
  artifacts, built by `tools/rootfs/build.sh` and `tools/rootfs/stage-app-artifacts.sh`.
- **No code is vendored from any reference.** What may be transcribed and what is clean-room only is
  decided per licence — [§8.4](architecture/cross-cutting.md).
- **Strict test-first development** with a per-step evidence gate — `AGENTS.md`.

### Organisational

- Study material lives in `reference/`, which is **gitignored**. No durable document and no code
  comment may depend on it ([ADR-0001](adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).
- Every step closes with Maestro flows on a real device, with screenshots and logs kept locally in
  `evidence/<step>/`, never committed (ADR-0132).

### Tooling and gates

ktlint · detekt · Android Lint · pre-commit · JUnit · Compose UI test · Maestro · plus the project's
own Python gates in `scripts/` (file length, Maestro output assertions, device secrets, monospace
home, busybox seccomp, palette consumers, driver isolation, doc citations).

## 3. Context and scope

```
┌────────────────────────────── Android device ──────────────────────────────┐
│                                                                            │
│  ┌──────────────────────┐        ┌──────────────────────────────────────┐  │
│  │ Jupydroid (Compose)   │       │ Space — musl rootfs in filesDir      │  │
│  │  Explorer · Editor    │       │                                      │  │
│  │  FileEditor · Terminal│◄─────►│  jupyter_server  (127.0.0.1, token)  │  │
│  └──────────┬───────────┘  HTTP  │        │                             │  │
│             │             + WS   │        ├─ ipykernel   (subprocess)   │  │
│             │                    │        ├─ terminado → busybox ash    │  │
│             │                    │        └─ pylsp      (stdio)         │  │
│             │                    └──────────────────┬───────────────────┘  │
│             │   one shared filesystem               │                      │
│             └───────────────────────────────────────┘                      │
│                  notebooks · data · outputs                                │
└────────────────────────────────────────────────────────────────────────────┘
                                     │
                        only for installing packages
                                     ▼
                                  PyPI
```

| Partner | Interface | Why |
|---|---|---|
| `jupyter_server` | HTTP + WebSocket on loopback, token-authenticated | sessions, kernels, nbconvert, terminado |
| `ipykernel` | the Jupyter wire protocol over the session's WebSocket | executes cells; DAP rides the control channel |
| `pylsp` | LSP over stdio | diagnostics, completion, hover, definition, format, rename |
| Android platform | `FileProvider` + `ACTION_SEND`, `ProcessLifecycleOwner` | sharing a document out; knowing the app was left |
| PyPI | HTTPS, through the rootfs's own CA bundle and a `getaddrinfo` shim | `%pip install` |

## 4. Solution strategy

| Problem | Approach | Where |
|---|---|---|
| Android forbids executing files in `filesDir` | proot ships in `jniLibs`; every Space process runs under it with the Space's own directory as `/`, so the image's own ELFs and `#!` scripts exec themselves | [§8.1](architecture/cross-cutting.md) |
| Android's seccomp filter kills a musl process on a refused syscall | handle SIGSYS and return; the kernel has already made the call return `-ENOSYS` | [§8.2](architecture/cross-cutting.md) |
| Re-implementing Jupyter would lose fidelity | run the **real** server and kernel, and speak their protocol | [§6.3](architecture/runtime-views.md) |
| A device cannot run a Space at all (x86_64), and tests need no process | every port has a `Fake…`, which is also what the container defaults to | [§5.3](architecture/building-blocks.md) |
| Two clients would each start the server, and starting it stops it first | one `BaseSpaceServer`, and `PerRunningServer` per client | [§5.3](architecture/building-blocks.md) |
| A rotation rebuilt the whole object graph, and with it a second server | the container is the **process's**, not the activity's | [§6.2](architecture/runtime-views.md) |
| A phone has one pane and a tablet two | `ListDetailSceneStrategy` at ≥ 840dp; panes pair on metadata, never on position | [§6.1](architecture/runtime-views.md) |

## 7. Deployment view

One APK. Three kinds of artifact reach the device inside it.

| Artifact | Where in the APK | Where at runtime |
|---|---|---|
| Compose app | `classes.dex` | — |
| `rootfs-<abi>.tzst` | `assets/spaces/base/` | unpacked once into `filesDir/spaces/base/` by `BaseSpaceInstaller` |
| `libproot.so`, `libproot-loader.so` | `jniLibs/arm64-v8a/` | extracted by the platform to `/data/app/…/lib/arm64-v8a/`, the only place execution is permitted |

The rootfs asset and the ELFs are **build artifacts, not committed files**:

```sh
tools/rootfs/build.sh arm64-v8a
tools/rootfs/stage-app-artifacts.sh arm64-v8a
./gradlew :app:assembleDebug
```

Every Space process runs under proot with the Space's own directory as `/`, so an install is an
extract, a sweep of the links a pre-proot install left, and the kernelspec — nothing inside a
Space may carry a path into `nativeLibraryDir`, which moves on every app update.

x86_64 ships no rootfs and no proot — no Space can run there — so the app installs and the UI
runs against fakes.

## 9. Architectural decisions

One decision per file in [`adr/`](adr/), MADR-named `NNNN-title-with-dashes.md`. This section is the
index and nothing more; the decision itself is always in the ADR.

```sh
grep -rn "ADR-0001" docs/ app/src/ tools/     # everything about one decision
grep -rln "^Status: superseded" docs/adr/     # decisions that have been replaced
```

| ADR | Title | Status |
|---|---|---|
| [0001](adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md) | Separate documents by lifetime, not by topic | accepted |
| [0002](adr/0002-ship-executables-in-jnilibs-and-reach-them-by-symlink.md) | Ship every executable in `jniLibs/` and reach it through a symlink | superseded by [0073](adr/0073-a-space-owns-its-rootfs-and-runs-under-proot.md) |
| [0003](adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md) | Use musl, not glibc, and ship a runtime for arm64 only | accepted |
| [0004](adr/0004-handle-sigsys-and-return.md) | Handle SIGSYS and return, rather than avoiding refused syscalls | accepted |
| [0005](adr/0005-interpose-getaddrinfo-rather-than-redirect-resolv-conf.md) | Interpose `getaddrinfo()` rather than trying to redirect `/etc/resolv.conf` | accepted |
| [0006](adr/0006-build-busybox-here-with-suid-compiled-out.md) | Build busybox here, with `CONFIG_FEATURE_SUID` compiled out | accepted |
| [0007](adr/0007-name-the-spaces-shell-once-in-shell.md) | Name the Space's shell once, in `SHELL` | accepted |
| [0008](adr/0008-work-around-two-android-hazards-inside-cpython.md) | Work around two Android hazards inside CPython, and keep them named | accepted |
| [0009](adr/0009-keep-kernel-logging-out-of-cell-output.md) | Keep kernel logging out of cell output, and assert it | accepted |
| [0010](adr/0010-a-space-is-a-directory-and-its-id-comes-from-the-scan.md) | A Space is a directory, and its id comes from the scan | accepted |
| [0011](adr/0011-install-packages-into-the-spaces-user-site-via-environment.md) | Install packages into the Space's own user site, steered by environment | accepted |
| [0012](adr/0012-ship-the-rootfs-as-zstd.md) | Ship the rootfs as zstd, because the decoder was the floor | accepted |
| [0013](adr/0013-ship-bytecode-invalidated-by-checked-hash.md) | Ship bytecode in the image, invalidated by `checked-hash` | superseded by [0226](adr/0226-a-shipped-bytecode-cache-validates-by-mtime.md) |
| [0014](adr/0014-uninstall-rfc3987-syntax-from-the-image.md) | Uninstall `rfc3987-syntax` from the image, rather than removing it from the lock | accepted |
| [0015](adr/0015-rewrite-history-once-to-take-the-device-out-of-it.md) | Rewrite history once, before the first push, to take the device out of it | accepted |
| [0016](adr/0016-name-every-gate-task-explicitly.md) | Name every gate task explicitly; never rely on an aggregate | accepted |
| [0017](adr/0017-prune-stale-evidence-frames-from-a-per-flow-manifest.md) | Prune stale evidence frames from a per-flow manifest | accepted |
| [0018](adr/0018-transcribe-under-permissive-licences-clean-room-otherwise.md) | Transcribe under permissive licences; clean-room everything else | accepted |
| [0019](adr/0019-an-activity-counter-lives-where-its-lifetime-matches.md) | An activity counter lives wherever its lifetime matches the question | accepted |
| [0020](adr/0020-the-terminals-colour-ramp-lives-in-terminal.md) | The terminal's colour ramp lives in `terminal/`, beside the code it serves | accepted |
| [0021](adr/0021-nbformat-is-an-open-format-so-unknown-fields-round-trip.md) | nbformat is an open format, so unknown fields round-trip verbatim | accepted |
| [0022](adr/0022-kernels-start-through-sessions-and-one-tree-is-the-root.md) | Kernels start through sessions, and one tree is everybody's root | accepted |
| [0023](adr/0023-an-unanswered-greeting-replaces-the-kernel-once.md) | An unanswered greeting replaces the kernel, and is never asked twice | accepted |
| [0024](adr/0024-the-app-stops-its-own-server-so-the-app-repairs-what-that-breaks.md) | The app stops its own server, so the app repairs what that breaks | accepted |
| [0025](adr/0025-a-kernel-is-ended-by-a-command-never-by-closing-the-document.md) | A kernel is ended by a command, never by closing the document | accepted |
| [0026](adr/0026-a-terminal-is-ready-when-setup-arrives.md) | A terminal is ready when `setup` arrives, and its socket belongs to the attach | accepted |
| [0027](adr/0027-cell-semantics-come-from-notebookactions.md) | Cell semantics come from `NotebookActions`, not from what looks reasonable | accepted |
| [0028](adr/0028-there-are-two-undos-and-a-cell-operation-never-restores-text.md) | There are two undos, and a cell operation never restores text | accepted |
| [0029](adr/0029-a-selection-is-a-contiguous-run.md) | A selection is a contiguous run, and it is the operand of almost every cell command | accepted |
| [0030](adr/0030-a-run-has-a-range-and-the-command-owns-the-caret.md) | A run has a range, and the command rather than the range owns the caret | accepted |
| [0031](adr/0031-splitting-reads-the-editor-so-a-cell-owns-one-text-state.md) | Splitting reads the editor, so a cell owns one text state | accepted |
| [0032](adr/0032-a-raw-cell-is-an-editor-and-nothing-else.md) | A raw cell is an editor and nothing else, and running one does nothing | accepted |
| [0033](adr/0033-a-heading-owns-a-section-derived-not-stored.md) | A heading owns a section, and what a collapsed one hides is derived | accepted |
| [0034](adr/0034-adopting-a-rewrite-belongs-to-the-cell-reporting-to-the-field.md) | Adopting a rewritten source belongs to the cell; reporting an edit to the field | accepted |
| [0035](adr/0035-unrendered-is-not-the-same-as-asked-for.md) | Unrendered is not the same as asked for, and only a tap asks | accepted |
| [0036](adr/0036-three-view-toggles-and-two-defaults-kept-against-the-reference.md) | Three view toggles, and two defaults kept against the reference on purpose | accepted |
| [0037](adr/0037-the-table-of-contents-is-two-presentations-of-one-derived-tree.md) | The table of contents is two presentations of one derived tree | accepted |
| [0038](adr/0038-the-lexer-is-generated-never-hand-written.md) | The Python lexer is generated, never hand-written | accepted |
| [0039](adr/0039-a-compose-native-cell-editor-not-a-webview.md) | A Compose-native cell editor, not a WebView | accepted |
| [0040](adr/0040-the-presentation-reference-is-vs-code-behaviour-stays-jupyterlab.md) | The presentation reference is VS Code; the behaviour reference stays JupyterLab | accepted |
| [0041](adr/0041-parity-with-the-resolved-themes-outranks-the-contrast-floor.md) | Parity with the resolved VS Code themes outranks the contrast floor | accepted |
| [0042](adr/0042-a-search-match-is-a-wash-and-the-palette-states-its-colours.md) | A search match is a wash, a link is told apart by its underline, and the palette states its colours | accepted |
| [0043](adr/0043-every-search-is-a-regex-and-typing-finds-without-moving.md) | Every search is a regex, and typing finds without moving the notebook | accepted |
| [0044](adr/0044-reaching-a-cell-reveals-it-in-two-strengths.md) | Reaching a cell reveals it, in two strengths, and the search bar takes the notebook's | accepted |
| [0045](adr/0045-a-shell-is-reached-through-a-path-named-sh.md) | A shell is reached through a path named `sh`, and all 304 applets with it | accepted |
| [0046](adr/0046-a-transcription-is-diffed-against-its-source-not-reviewed.md) | A transcription of an algorithm is diffed against its source, not reviewed | accepted |
| [0047](adr/0047-two-panes-start-at-expanded-and-the-scene-strategy-keeps-every-entry.md) | Two panes start at expanded, and the scene strategy keeps every entry an entry | accepted |
| [0048](adr/0048-touch-rules-measured-on-device.md) | Touch rules, and the four that cost something to learn | accepted |
| [0049](adr/0049-a-gap-has-a-name-and-the-type-scale-is-taken-whole.md) | A gap has a name, and Material's type scale is taken whole where its colours are not | accepted |
| [0050](adr/0050-reads-hit-the-repository-server-side-algorithms-do-not.md) | Reads may hit the repository; server-side algorithms may not be re-implemented | accepted |
| [0051](adr/0051-an-export-is-named-by-the-server-and-the-menu-offers-what-was-measured.md) | An export is named by the server, and the menu offers what was measured | accepted |
| [0052](adr/0052-kernel-history-is-the-kernels-and-a-walk-belongs-to-its-cell.md) | Kernel history is the kernel's, and a walk belongs to the cell it started in | accepted |
| [0053](adr/0053-a-cell-at-rest-carries-no-mark-and-the-editor-border-is-the-boundary.md) | A cell at rest carries no mark, and the editor's border is the cell's boundary | accepted |
| [0054](adr/0054-the-shell-has-one-side-area-and-the-activity-bar-sits-beside-it.md) | The shell has one side area, and the activity bar sits beside the whole thing | accepted |
| [0055](adr/0055-the-bottom-bar-is-drawn-wherever-the-shell-draws-one-pane.md) | The bottom bar is drawn wherever the shell draws one pane | accepted |
| [0056](adr/0056-the-notebooks-action-row-is-a-reactive-toolbar.md) | The notebook's action row is a `ReactiveToolbar`, and the overflow is its popup opener | accepted |
| [0057](adr/0057-the-cell-keeps-its-header-strip-and-the-run-gutter-is-declined.md) | The cell keeps its header strip, and VS Code's run gutter is declined | accepted |
| [0058](adr/0058-the-breadcrumb-is-ancestors-only-and-the-chrome-ramp-is-vs-codes.md) | The breadcrumb is ancestors only, and the chrome ramp is VS Code's | accepted |
| [0059](adr/0059-many-documents-live-in-the-stack-and-a-tab-is-an-ordering.md) | Many documents live in the back stack; a tab is an ordering, not a screen | accepted |
| [0060](adr/0060-workspace-search-transcribes-the-glob-language-and-declines-three-files.md) | Workspace search transcribes the glob language and declines three kinds of file | accepted |
| [0061](adr/0061-replace-across-files-goes-through-the-open-documents-model.md) | Replace across files goes through the open document's model, not the filesystem | accepted |
| [0062](adr/0062-the-activity-bars-order-takes-both-references.md) | The activity bar's order takes both references, and neither could state it alone | accepted |
| [0063](adr/0063-kernel-choice-is-a-dialog-and-a-patch-on-the-session.md) | Kernel choice is `selectKernel`'s dialog and a `PATCH` on the session | accepted |
| [0064](adr/0064-a-files-name-is-its-identity.md) | A file's name is its identity | accepted |
| [0065](adr/0065-the-kernel-indicator-shows-status-first-and-solid-means-active.md) | The kernel indicator keeps its status when the name goes, and solid means active | accepted |
| [0066](adr/0066-a-retired-attribution-is-deleted-not-rewritten.md) | Delete a retired attribution; do not rewrite it as a commit SHA | accepted |
| [0067](adr/0067-a-parity-ledger-stores-verdicts-and-produces-its-counts.md) | Store a parity verdict; produce every count beside it | accepted |

## 10. Quality requirements

| Quality | Scenario | How it is held |
|---|---|---|
| Fidelity | A cell's output renders as the kernel sent it — stream, traceback with ANSI, PNG, `text/html`, tables | `KernelOutputs` maps the wire shapes; instrumented tests render each |
| Format safety | A notebook written by another tool round-trips without loss | unknown fields ride as `PreservedJson`; a duplicated cell keeps them |
| Responsiveness | The server is not started until something needs it, and stops when the app is left | `BaseSpaceServer` is lazy; `IdleServerStopper` reads `ActiveCellRuns` |
| Layer purity | `domain` never gains an `android.*` import | `ArchitectureGuardTest`, per commit |
| Contrast | Every foreground/background pair meets its floor | `EditorPaletteTest` |
| Reachability | Every action is reachable at phone width, not only on a tablet | Maestro flows run narrow and wide |
| Documentation integrity | No code comment cites something that will be deleted | `scripts/check_doc_citations.py` |

## 11. Risks and technical debt

Measured, not speculative. A gap closes by being fixed and re-measured, not by being re-described.

### GAP-001 — Workspace search does not reach a notebook's outputs

`webviewResults` is the third field of `INotebookCellMatchNoModel` and only the other two are built.
Three things hold it shut, and only the first is a preference: JupyterLab's own `output` filter is off
by default while VS Code's is on but hidden unless a notebook is open; `SearchHit.outputAt` indexes
the **rendered** outputs (`renderedOutputsOf`), which drop `ClearOutput`, so a disk-side raw index
would name a different output from the one drawn; and the rule for *which* outputs have searchable
text lives in `ui/editor/`, which `data/` may not import. The prerequisite is one home for that rule,
and it carries a real design question with it — the mime ranking that makes `text/plain` lose to
`text/html`.

### GAP-002 — Workspace search matches line by line, so a pattern spanning lines finds nothing

The reference decides multiline from the pattern itself (`isMultilineRegexSource` onto
`IPatternInfo.isMultiline`). Ours is bounded on purpose: a result row *is* a line, so matching over
the whole file would count hits no row could draw, and `matchedLinesIn` says so. The cost is a real
parity gap — `def foo\n    return` is a search a user can reasonably type. Closing it means a result
row that spans lines, which is a presentation problem before it is a matching one.

### GAP-003 — A refused syscall that a package genuinely needs is still fatal

`mbind` was tolerable; nothing guarantees the next one is. Bounded and observable, because refusals
are reported — [§8.2](architecture/cross-cutting.md).

### GAP-004 — `PythonTypingRules` reads the line as text, not as tokens

Two misses share one cause, and one fix. A block opener with a trailing comment (`if x:  # note`)
gets no extra indent level, and the line being typed is never re-indented: the reference's
`smartIndent` key runs `indentOnInput`, which dedents `else:`/`elif`/`except`/`finally:`/`case` and
reindents on a typed `)`/`]`/`}` (`@codemirror/lang-python@6.2.1`'s own regexp, gated at
`packages/codemirror/src/extension.ts:918-925`), and nothing here does either direction. Fixing
both means asking the lexer where the tokens are, a dependency the transformation does not
otherwise have. Replacing a selection is likewise left alone rather than wrapped in the typed
bracket — that half is a decline, not a miss: wrapping is a separate feature, and half-doing it
leaves an unmatched closer.

### GAP-006 — Three dependency rules held only by convention

Repaired where it was measured, with one correction: the documented `ui ↛ data` was already false —
eight `ui/` files import `data.fake.*` as constructor defaults, which is the manual-DI mechanism
[§5.6](architecture/building-blocks.md) prescribes. The rules as they actually hold are now gated by
`ArchitectureGuardTest`: `ui` names no real-adapter package (`data.disk`/`space`/`intent`), `data`
names no `ui`/`di`, and a real adapter is named only inside `data/` and at the composition root
(`di/`, `JupydroidApplication.kt`) — [§5.4](architecture/building-blocks.md). The same pass found
`glob/` absent from the purity guard's package list — §5.2 counted it, the guard never did — and it
is in it now.

### GAP-010 — No server-generation signal reaches the editor

The kernel indicator can read *Idle* for a kernel the idle stopper has already stopped, for exactly one
window: backgrounded past the grace, returned, nothing run yet. It corrects itself on the next run — the
stale session is refused, `NotebookKernelSession.reopeningIfStale` drops it, and the status falls to
`STARTING` ([ADR-0065](adr/0065-the-kernel-indicator-shows-status-first-and-solid-means-active.md)).

The honest fix is a **server-generation signal reaching the editor**, which `BaseSpaceServer` already
counts. That is a new port surface rather than a UI patch, which is why it is recorded here.

### GAP-009 — Restart Kernel is not reachable from the Console

Both `vscode-jupyter` and JupyterLab keep Restart on the console's own primary toolbar — unlike
Interrupt, which neither exposes outside a menu or the palette — so its absence here is a real parity
gap.

It is not simply added because of cross-object staleness, not effort. `ConsoleViewModel` holds a
`NotebookKernelSession` built by `NotebookKernel.attachConsole()`, which is a **second object**,
merely constructed with the notebook's own live session *value* at that moment rather than a shared
reference to it. A Console-side `restart` would genuinely restart the kernel process — both objects
resolve the same session id — but the notebook's own `kernelRestarting`/`kernelConnected` state would
never hear about it: no spinner, no "variables will be lost" warning, no staleness signal at all on
the screen that owns the kernel's lifecycle. Restart is also meant to sit behind a confirmation,
which a Console-side call would need its own copy of.

Both are solvable; neither is a control-placement change.

### GAP-008 — The local gate did not compile `androidTest`

Measured, not reasoned about: an instrumented test file with an unresolved reference survived the
whole documented gate — `ktlintCheck`, the three named source-set checks, `detekt`, `lintDebug`,
`testDebugUnitTest`, `assembleDebug` — with `BUILD SUCCESSFUL`. The next `connectedDebugAndroidTest`
failed at `compileDebugAndroidTestKotlin` with `Unresolved reference`.

**Every task in that list stopped short of the source set.** `assembleDebug` compiles `main`;
`testDebugUnitTest` compiles `test`; `ktlintAndroidTestSourceSetCheck` is a *formatter*, and a
formatter parses without resolving. The pre-commit hooks inherited the gap, since they ran the same
tasks. The cost was bounded — a broken instrumented test cannot reach a device — but it surfaced
only after a device run had been queued, and a commit could carry it.

Repaired where it was measured: `compileDebugAndroidTestKotlin` rides the `unit-tests` hook's one
gradle call, and the documented command names it — seconds, and the gate now compiles the source
set instead of discovering the break at `connectedDebugAndroidTest`.

### GAP-012 — `is_complete_request` is never asked, so the Console cannot know a block is unfinished

The shipped kernel dispatches it (`ipykernel`'s own `msg_types`, `kernelbase.py` in the rootfs) and
nothing here sends it. The reference asks it where a user submits a block that may continue —
`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`
`packages/console/src/widget.ts:979` and `packages/notebook-extension/src/index.ts:1962`. Ours has a
Console (`ui/console/`), so the absence is reachable: submitting `for i in range(3):` executes it
and takes the `SyntaxError` rather than waiting for the body.

Bounded by what the kernel does on its own: an incomplete block is an ordinary Python error, not a
hang.

### GAP-013 — There is no comm channel, so no `ipywidgets`

`comm_info_request` is one of the ten shell messages the shipped kernel answers, and `comm_open` /
`comm_msg` are how a kernel-side object and a client-side view talk. None is sent or read
(`data/space/JupyterMessage.kt` builds five message types; `KernelOutputs` maps none of the three).

Not in [§1](architecture.md)'s out-of-scope list, which names the file viewers, `metadataform`,
`celltags`, `workspaces` and `logconsole` — so this is an unrecorded absence rather than a declined
one. It is also the largest of the three: a widget is a renderer, a protocol and a state model, and
the reference itself has no caller for `comm_info_request` inside `packages/` because the feature
lives in a separate project.

### GAP-015 — A cell clipboard pastes below, and only below

The reference pastes three ways — `notebook:paste-cell-below`, `paste-cell-above` and
`paste-and-replace-cell` — all three in its Edit menu
(`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`
`packages/notebook-extension/schema/tracker.json:51-60`), while its cell context menu offers below
alone, which is the one placement ours has (`CellActionItems.kt`'s `clipboardItems`). With no Edit
menu, the other two have no surface here at all. `withClipboardPasted` already takes the cell it
pastes from and computes where a collapsed section ends, so the transform is a placement parameter
rather than a new function; what is missing is where the rows go.

### GAP-016 — Code and outputs fold one selection at a time, never the whole notebook

`notebook:hide-all-cell-code`, `show-all-cell-code`, `hide-all-cell-outputs` and
`show-all-cell-outputs` are the reference's View menu (`tracker.json:125-165`); none exists here.
Headings already have their notebook-wide pair (`NotebookCellEdits.setAllHeadingsCollapsed`, in
`NotebookActionsMenu`), and `CellFolds.withSourceHiddenSet` / `withOutputsHiddenSet` take a list of
cell ids, so passing every code cell is the transform. The cost is four rows in a menu that is
already the reference's View menu, and a decision about whether they are four rows or two toggles.

### GAP-017 — Output text cannot be selected, so it cannot be copied

Outputs draw through a plain `Text` (`ui/editor/CellOutputsView.kt`'s `OutputText`) and nothing in
the app wraps them in a `SelectionContainer`. A long press on an output selects nothing — measured
on the tablet, no toolbar appears. The reference's `notebook:copy-selected-text` falls back to the
page's selection when the editor has none, which is how text is copied *out* of a result there
(`packages/notebook-extension/src/index.ts:3786-3820`). Text inside a cell's source is the platform
field's and works ([ADR-0068](adr/0068-text-inside-a-cell-is-its-fields.md)); this is the half with
no field behind it. `notebook:copy-to-clipboard`, which copies a whole output, is the rendering
audit's, and closing either changes what the other has to do.

### GAP-018 — A cell's text undo has no touch control

The history exists and works: Compose's `TextFieldState` answers `Ctrl+Z` and `Ctrl+Shift+Z`, one
entry per run of typing, measured on the tablet
([ADR-0068](adr/0068-text-inside-a-cell-is-its-fields.md)). What is missing is a way to reach it
without a hardware keyboard. The reference puts `notebook:undo` / `notebook:redo` in Edit → Undo /
Redo (`packages/notebook-extension/src/index.ts:5365-5372`); the platform text toolbar has no Undo
item; and the undo pair on this app's bar is the **cell-operation** history, which is a different
scope by design (`CellUndo.kt`). Closing it means deciding which history a single visible Undo
reaches while a cell has the caret — VS Code answers that by focus — rather than adding a second
pair of arrows.

### GAP-019 — Markdown cells cannot be rendered together without running the notebook

`notebook:render-all-markdown` (*"Render All Markdown Cells"*, the reference's Run menu,
`tracker.json:205-215`) renders every markdown cell and runs nothing
(`packages/notebook/src/actions.tsx:968-990`). Here the only notebook-wide render is Run All's
markdown branch (`NotebookCellRuns`, through `MarkdownEditing.withMarkdownRendered`), so closing
every open markdown editor costs executing every code cell. `withMarkdownRendered` already takes a
list of cell ids; the gap is a surface.

### GAP-021 — There is no way back to the cell that is running

`notebook:select-last-run-cell` (*"Select current running or last run cell"*) is what clicking the
notebook's execution indicator does
(`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`
`packages/notebook/src/executionindicator.tsx:93-99`). It picks the latest
`metadata.execution['iopub.status.busy']`, so it does nothing unless `recordTiming` is on
(`packages/notebook/src/actions.tsx:2117-2151`). Ours records a start for every run without asking
(`CellExecution.startedAt`, `ui/editor/CellExecution.kt`), so the data is already there, but the
kernel indicator jumps nowhere. A Run All that has scrolled away from the cell it is executing
leaves no way to find it except scrolling.

### GAP-022 — Edited cells have no back and forward

`notebook:select-last-modified-cell` and `select-next-modified-cell` walk a back/forward stack of
the cells most recently edited (`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`
`packages/notebook/src/widget.ts:2538-2616`). They are the table of contents' two toolbar arrows
(`packages/notebook/src/toc.ts:846-868`). Nothing here records which cell was edited, and the table
of contents has no toolbar. The stack is the reference's `@experimental` API. The table of contents
itself belongs to the search audit, so the gap is recorded rather than costed.

### GAP-024 — A completion row's documentation is never fetched

`completionItem/resolve` is the ask that turns a completion row into its documentation, and the
reference routes it (`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`
`packages/lsp/src/tokens.ts:866`). The shipped `pylsp 1.15.0` advertises `resolveProvider: true`
on its `completionProvider`, and a probe on the device measured the resolve reply carrying
`detail` plus a markdown `documentation` where the completion reply carries neither. Nothing
here sends it — `LspCompletion.kt` decodes the completion reply's own fields and stops — so a
popup row shows its label and kind and never its docstring. The kernel-side twin the reference
uses for the same resolve (`requestInspect` in `completer/default/kernelprovider.ts:113`) is the
unasked `inspect_request` of [ADR-0069](adr/0069-a-cells-hover-asks-the-source-not-the-live-object.md).

### GAP-025 — `textDocument/references` is advertised and never asked

The shipped `pylsp` advertises `referencesProvider`, and the reference routes the ask
(`packages/lsp/src/tokens.ts:875`) — its Find All References surface. Nothing here sends it:
`LanguageServerPort` carries no operation for it and no editor surface would drive one. The
probe measured the reply shape (`Location[]` into the same document) and one wire rule an
implementation owes: `pylsp` rejects the ask with `-32602` unless `context.includeDeclaration`
is set. The gap is a surface, not a transport.

### GAP-026 — `textDocument/documentHighlight` is advertised and never asked

The shipped `pylsp` advertises `documentHighlightProvider`, and a probe measured the reply —
`[{range, kind}]` with `kind` splitting reads from writes. The reference routes it
(`packages/lsp/src/tokens.ts:870`) as the occurrences highlight a caret on a symbol paints on
its other uses. Nothing here sends it, and nothing in the cell editor would draw it. It is the
visible half of GAP-025's question.

### GAP-027 — `textDocument/documentSymbol` is advertised and never asked

The shipped `pylsp` answers `documentSymbol` with a flat `SymbolInformation[]` —
`location`/`containerName`/`kind`, probe-measured — and the reference routes it
(`packages/lsp/src/tokens.ts:871`) as the outline a symbol list is drawn from. Nothing here
sends it; the notebook's table of contents is a different surface, fed by markdown headings
rather than symbols. What is missing is the outline and the pane it would live in.

### GAP-028 — `textDocument/typeDefinition` is advertised and never asked

The shipped `pylsp` replies `typeDefinitionProvider: true`, and the reference routes the ask
(`packages/lsp/src/tokens.ts:878`). Ours asks `definition` alone (`NotebookDefinition`): the
jump lands on the symbol's own site and never on its *type's* site — the half of the jump a
`None`-or-`Any`-shaped definition needs. No surface offers it.

### GAP-029 — The file editor asks a language server nothing

`ui/fileeditor/` opens, edits and saves a text file with the notebook's own typing rules and
highlighting, and never names `LanguageServerPort` — no completion, no diagnostics, no
`textDocument/formatting`, which the shipped `pylsp` answers through black and which only the
notebook's `rangeFormatting` ever approaches (`NotebookFormat`). The reference's file editor
rides the same document adapter as its notebook (`packages/lsp/src/adapters/`), so a `.py` file
opened here is the one place a language feature is expected and unreachable.

### GAP-030 — No configuration route reaches `pylsp.plugins.*`

The shipped server reads plugin configuration from three routes and nothing here writes any of
them: `initialize`'s `initializationOptions`, sent `null` (`LspWire.initializeParams`);
`workspace/didChangeConfiguration`, never sent — pylsp's own
`m_workspace__did_change_configuration` merges `settings["pylsp"]` and re-lints every open
document (`usr/lib/python3.12/site-packages/pylsp/python_lsp.py:832` in the shipped rootfs); and
`workspace/configuration`, which `JsonRpcChannel.answerServerRequest` declines with
`result: null`. With `rootUri` also `null`, even its `configurationSources` files have no
project to be read from. The server therefore runs factory defaults: `pylint` stays disabled
(`plugins/pylint_lint.py`'s own `"enabled": False`), and autopep8 sees no `pycodestyle` keys —
the reason `LanguageFormatOptions`' docstring already names for an editor indent unit that
cannot reach the formatter.

### GAP-031 — Completion waits on a session, so a document's own tokens are never offered

The reference's completer merges providers by rank, and the always-applicable one —
`CompletionProvider:context` at rank 500 (`packages/completer/src/default/contextprovider.ts`,
`completer-extension/schema/manager.json`'s `availableProviders`) — answers from the tokens
already in the document, needing no kernel and no server. Ours asks only behind
`session.opened` (`NotebookCompletion`), and the ask rows hide until `kernelConnected`
(`EditorContent.kt`): a notebook that has never run completes nothing, and a word that exists
only in a comment or a not-yet-bound line is offered by nobody even when it has. The token
source is a cell-side read, so closing this wants no new wire — a provider that reads the
cells' own text.

### GAP-032 — There is no inline completion channel, so history never suggests

The reference's second completer channel is `IInlineCompletionProvider` — grey continuation
text accepted in place — and the one provider riding it is `HistoryInlineCompletionProvider`
(`packages/completer/src/default/inlinehistoryprovider.ts`), which turns `history_request`
replies into frequency-ranked suggestions. Ours holds the wire (`history_request` is `present`
in the ledger's `AUD-001` table) but the channel is absent whole: `CompletionPopup` is a list a
tap accepts, and no field renders a suggestion ahead of the caret.

### GAP-033 — A cell's editor carries exactly one selection

`TextFieldState` holds a single `TextRange`, so the reference's three multi-selection keys have
no shape here: `rectangularSelection` (the Alt-drag block), `extendSelection` (`Mod-Shift-L`,
select-all-matches) and `allowMultipleSelections`
(`packages/codemirror/src/extension.ts:821-835`, `:864-876`, `:988-998`). It is the same bound
`notebook:split-cell-at-cursor` already met — one selection, so two or three fragments, never
more (`CellSplit.kt`). A fix is
platform-shaped rather than local: Compose would have to grow multi-cursor state, or the feature
stays declined.

### GAP-034 — A `!pip` cell gets no static diagnostic

`vscode-jupyter` runs a provider that is no language feature at all — a static scan turning
`!pip install` / `!conda` / `%matplotlib`-outside-a-notebook cells into diagnostics with a
`%pip` quick fix
(`vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155`
`src/standalone/intellisense/diagnosticsProvider.ts`). Ours flags nothing outside what `pylsp`
pushes, and pyflakes has no such rule. JupyterLab itself ships nothing like it, so the gap is
against the extension reference alone.

### GAP-035 — The diagnostics watch gates on the kernel session, though `pylsp`'s lifetime is the Space's

`NotebookDiagnostics.keepSynced` sends the virtual document's `didChange`s only while
`kernelConnected` holds (`app/src/main/java/com/jupydroid/app/ui/editor/NotebookDiagnostics.kt`)
— the asks' own "a runtime was paid for" gate borrowed for the watch, since a sync lazily spawns
the server. But `pylsp` is the app's own subprocess: spawned by any sync, stopped only by the
idle stopper's `stopServer` (`app/src/main/java/com/jupydroid/app/di/AppContainer.kt`). The gate
is wrong in both directions. A session ended elsewhere — `NotebookKernelSession.endIfMatches`,
the Running panel's shutdown — stops the syncs while the server and its document live on, and the
marks freeze in `diagnosticsByCellId` on whatever lines they last mapped, drifting wrong under
fresh typing until a reconnect resyncs. The other way, a session the idle stopper left stale
still reads `kernelConnected`, so typing respawns ~60 MB of `pylsp` while `jupyter_server` is
still down — the boot a gate exists to prevent, paid anyway. The repair is a watch keyed on the
server's existence rather than the session's — a "is there a server" the port does not answer
today — or clearing the marks at the drop; either is a build item, not an audit's.

### GAP-036 — Find is the notebook's alone: no in-document search reaches the file editor or the terminal

JupyterLab gives every document kind a search surface: `fileeditor:find` drives CodeMirror's own
panel (`execCommand(findNext)`, `packages/fileeditor-extension/src/commands.ts:624-641`), mounted
by the `searchWithCM` editorConfig key (`packages/codemirror/src/factory.ts:28`), and the
documentsearch overlay reaches the rest through `ISearchProviderRegistry` — file editor, csv,
tsv and terminal registrations beside the notebook's
(`packages/fileeditor-extension/src/index.ts:288`,
`packages/terminal-extension/src/index.ts:411`). Ours has the notebook's find bar and nothing
else: `FileEditorScreen` can only *land* a workspace-search result (`reveal`), not find inside
the file, csv/tsv documents open there too, and `TerminalPaneScreen` has no find at all. The
shape a fix takes is a find surface on the file editor's field plus a terminal one — both
borrowed from `SearchQuery`/`searchHits`, which are already document-order walks over plain text.

### GAP-037 — The `selection` search filter cannot see text inside a cell

The reference's filter has two modes and ours carries one. `getSelectionState` answers
`"single"` when a single edit-mode cell holds a text selection, and the provider then searches
just the selected *lines*
(`packages/notebook/src/searchprovider.ts:166-174`, `:264-276`); with several cells marked it is
the marked run, which is the half `searchHits`' `onlySelected` reproduces. A narrower ask — the
lines inside one cell — has no shape here: `EditorUiState` keeps no per-field selection, which
is ADR-0068's split, so the find bar would need the focused field's `TextFieldState.selection`
handed up before the filter could mean it.

### GAP-038 — Workspace search reads no ignore files

`search.useIgnoreFiles` is **true** by default upstream — `.gitignore` and `.ignore` shape every
walk before a glob box is typed, with `useGlobalIgnoreFiles` and `useParentIgnoreFiles` beside it,
all three feeding `disregardIgnoreFiles` into the query
(`vscode/src/vs/workbench/contrib/search/browser/searchView.ts:1666-1671`,
`search.contribution.ts:142-158`). `SearchFilter` knows `include`/`exclude` globs and the eight
registered defaults and nothing else: a workspace holding a git checkout is searched through
`build/` and `node_modules`-adjacent noise the user's own repository already excluded. The walk
itself has the right seam — `SearchFilter.searches`/`descendsInto` is asked of every path — so the
gap is a `.gitignore` reader feeding it, per directory.

### GAP-039 — The search box cannot be scoped to open editors or changed files

The include input mounts two toggles beside it — `onlySearchInOpenEditors` and
`onlySearchInChangedFiles` (`patternInputWidget.ts:210-227`) — and `commonQueryFromFileList`
rewrites the first into a query over exactly those resources (`queryBuilder.ts:258-263`); the
second rides the SCM provider's changed-file list. `SearchScope` carries the two glob boxes alone.
On this device the first one is the one that matters: the workspace is the whole Space, so
"narrow it to what I have open" is the small-screen scope a glob cannot express — and the answer
shape already exists, since `OpenDocuments` is the registry a scope like that would read.

### GAP-040 — The search panel's results take no action past a tap

A result row there can be opened and a file folded — that is all. The reference's tree answers to
**Dismiss** per element (which is also how a replace is narrowed without re-querying), **Replace**
per match, file and folder (`searchActionsRemoveReplace.ts:54-243`), and the view itself carries
Refresh, Clear Results, Cancel Search, collapse/expand-all and the copy actions
(`searchActionsTopBar.ts:42-157`, `searchActionsCopy.ts`), plus a query history on the input box.
None has a surface here — and Dismiss is not cosmetic: it is the difference between "replace
everywhere" and "replace everywhere *except* this".

### GAP-041 — Workspace results are a snapshot; the reference keeps them live

Two halves of one property. At query time the reference merges `getOpenEditorResults` — each open
editor's model searched as it stands, beating the disk hit for the same file
(`searchService.ts:127-145`, `:497-575`) — and asks an open *notebook* through its widget
(`notebookSearchService.ts:230-268`); ours walks the disk alone, with `DocumentAutosave` narrowing
the window to a debounce. Afterwards, `bindModel` re-matches a bound model on every
`onDidChangeContent` (`fileMatch.ts:135-175`, 250 ms) and `onFilesChanged` removes deleted
resources (`searchView.ts:2354-2370`); ours answers staleness only at the tap
(`MatchedLine.rangeIn`, `hitFor`) and at the replace (`editsAgainst` refuses). The seams to close
it already exist — `OpenDocuments` for the live content, `WorkspaceFiles.changes` for the
file events.

### GAP-042 — Selecting a match never shows what a replace would do

`search.useReplacePreview` defaults true: while the replace box is armed and non-empty, tapping a
match opens a diff editor of the file *as the replace would write it*
(`searchView.ts:2229-2237` → `replaceService.ts:140-167`, `toReplaceResource`). Ours always opens
the document itself — there is no second editor shape, and a user checking a rename's blast radius
gets only the counted confirm. The diff half of the machinery is what is missing; the edits
themselves (`editsAgainst` → `withEditsApplied`) are already computed before anything writes.

### GAP-043 — The outline lists every heading it finds

`maximalDepth` bounds the reference's list at 4 (`toc-extension/schema/registry.json`,
`filterHeadings` keeps `level <= config.maximalDepth` at `toc/utils/common.ts:50`), and an author
opts a heading out with `jp-toc-ignore`/`tocSkip` (`common.ts:104-106`, `markdown.ts:351-352` —
HTML headings and markdown tokens alike). `tableOfContentsHeadings` keeps both readings unbounded:
a `#####` five levels down and a heading marked skippable are listed exactly alike. The repair seam
is a filter over `tableOfContentsHeadings` for the depth cap; the opt-out wants a marker convention
read in `MarkdownDocument`'s parse and in `RenderedOutput`'s blocks.

### GAP-044 — A table-of-contents row is jump-only

`toc:run-cells` is *"Select and Run Cell(s) for this Heading"* — the heading's section marked and
run (`notebook-extension/index.ts:5124-5160`), mounted on the row's context menu
(`toc-extension/schema/registry.json:18-24`). VS Code mounts the same menu on an outline entry:
`notebook.section.runSingleCell`/`runCells` plus `foldSection`/`expandSection`
(`notebook/browser/controller/sectionActions.ts:30-248`). Here a row answers a tap and nothing
else — `TableOfContentsRows`' `onChoose` is the whole surface, so "run this section" and
"fold this section from the outline" have no shape. The pieces exist: `headingSectionOf` is the
same section the reference walks, and `RunRange`/`CellRangeSelection` are a long-press menu away.

### GAP-045 — The outline reads the notebook alone

`ITableOfContentsRegistry` gets five factories — the notebook, the LaTeX/Markdown/Python file
editors (`fileeditor-extension/index.ts:585-587`), the markdown viewer
(`markdownviewer-extension/index.ts:233`) — and VS Code's `OutlineModel` is `DocumentSymbol`-driven
for any provider (`documentSymbols/outlineModel.ts:196-255`), its view adding `followCursor`, sort
and filter (`outlineViewState.ts:12-53`). `FileEditorScreen` publishes no `DocumentOutline`, so a
`.md` or `.py` open in the file editor has structure nothing lists. `PythonTableOfContentsModel`
shows no language server is needed — it is a regex over `class`/`def`/`import` lines
(`fileeditor/toc/python.ts:21-111`) — so `GAP-029`'s LSP hole is adjacent but not the blocker. The
publish seam is the one `OpenDocumentOutline` already is.

### GAP-046 — The outline knows neither where the document is nor what it is doing

`onActiveCellChanged` → `setActiveHeading` draws the row owning the active cell `selected`
(`notebook/toc.ts:379-395`, `toc/tocitem.tsx:60-63`); `isRunning`/`data-running` marks each heading
idle/scheduled/running/error, a folded heading aggregating its subtree's worst (`toc.ts:397-556`).
VS Code's outline does both the other way — `followCursor` (`outlineViewState.ts:12-33`) and a
per-entry `exeState` bubble (`notebookOutlineEntryFactory.ts:95-117`). `TocRow` carries the heading,
its fold and its prefix — no current mark, no run state. The notebook's own run state already
exists per cell (`EditorUiState.executionOf`); the gap is carrying it onto the row.

### GAP-047 — A notebook can carry its own ToC config, and nothing reads it

`configMetadataMap` maps `toc-autonumbering`, `toc/number_sections`, `!toc/skip_h1_title` and
`toc/base_numbering` out of the notebook's metadata into the model's configuration
(`notebook/toc.ts:565-571`), applied on load and on `metadataChanged` (`toc.ts:347-377`,
`:467-469`) — a JupyterBook-style file keeps its own numbering rules. `EditorSettings.toc*` is
app-wide and the only layer here: a notebook that carries `toc/skip_h1_title` loses it on open.
The repair reads metadata where the notebook is read, not beside the app-wide settings.

### GAP-048 — A replace-all validates by re-splitting each resource once per match

`List<MatchedLine>.editsAgainst` is the staleness check a replace-all pays before a single write:
`stillAt` → `rangeIn` → `text.split("\n")`, **per match**
(`app/src/main/java/com/jupydroid/app/domain/model/TextEdit.kt`,
`app/src/main/java/com/jupydroid/app/ui/shell/WorkspaceReplace.kt`). The reference's version of the
check is a `versionId` compare per resource — O(matches) for the file
(`vscode/src/vs/workbench/contrib/bulkEdit/browser/bulkTextEdits.ts:213-216`). Ours is
O(matches × lines): a file holding a thousand matches re-splits its line list a thousand times, and
the same `rangeIn` is what a tapped match pays once on landing, where it costs nothing. The repair
splits each resource once and answers every match's range by index — the arithmetic `startOf`
already does — and changes no rule the refusal is built on.

### GAP-049 — A search reads each file whole into memory, and nothing bounds it

`DiskWorkspaceSearcher.readableTextAt` calls `File.readBytes()` — the entire file on the heap
*before* the NUL-byte check decides it was even text
(`app/src/main/java/com/jupydroid/app/data/disk/DiskWorkspaceSearcher.kt`), and `matchedCellsAt`
reads a notebook the same whole way. The reference delegates the read to ripgrep, which streams
the file and bounds it at `search.maxFileSize` (16 GB,
`vscode/src/vs/workbench/services/search/node/rawSearchService.ts:85-87`). A workspace here shares
a device: a dataset-sized file walked by a search is a read that can out-allocate the app before
one byte is weighed. The repair is the bound first — a size cap the walk reports rather than
swallows — and a streamed or mapped read second; the NUL rule stands either way and only needs a
window to look through.

### GAP-050 — The listing has no selection, so nothing acts on more than one row

`DirListing` keeps a `Set<string>` of selected paths and `selectAll()` fills it
(`jupyterlab/packages/filebrowser/src/listing.ts:543`); the `showFileCheckboxes`
column renders it, and `filebrowser:select-all`, the context menu's copy/cut/delete
over every selected item, and `copyShareableLink`'s `selectedItems().length === 1`
all ride it. Ours gives a row two gestures — a tap opens, a long-press opens that
row's own actions (`app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerScreen.kt`)
— so a batch act has no selection to consume and a single-item act hidden behind
`isVisible` has no way to appear. The repair starts with selection state on
`ExplorerUiState` — a long-press that selects first is the checkbox column's own
answer.

### GAP-051 — The browser cannot be aimed at a typed path

`filebrowser:open-path` runs an `InputDialog` that resolves the path against
`services.contents` and navigates or opens it
(`jupyterlab/packages/filebrowser-extension/src/index.ts:1476-1530`), and
`filebrowser:edit-path` swaps the crumbs for a `PathNavigator` inline
(`jupyterlab/packages/filebrowser/src/crumbs.ts:847`). Ours' crumbs are targets and
nothing else takes a path, so a deep directory is reachable only by tapping through
every level. The seam already exists — `browseRequest` navigates the browser from a
path (`app/src/main/java/com/jupydroid/app/Navigation.kt`); the missing piece is the
field that asks for one.

### GAP-052 — The listing shows every entry; nothing filters it

`showFileFilter` mounts a `FilenameSearcher` that narrows the listed rows by
substring — fuzzy-matched when `useFuzzyFilter`, scoped by `filterDirectories`,
cleared on navigation
(`jupyterlab/packages/ui-components/src/components/search.tsx:273`). Ours has no
listing filter; workspace search is a different act — it reads file *contents*
(`app/src/main/java/com/jupydroid/app/data/disk/DiskWorkspaceSearcher.kt`) — so a
long directory offers only scroll. The repair is a field over the loaded listing,
not a searcher: the entries are already in memory.

### GAP-053 — The listing's order and fields are fixed

A `DirListing` header click sets `sortState` — a key and a direction across name,
last_modified, file_size, date_created
(`jupyterlab/packages/filebrowser/src/listing.ts:322,1585`) — and VS Code exposes
`explorer.sortOrder`'s six modes plus lexicographic and reverse
(`vscode/src/vs/workbench/contrib/files/browser/files.contribution.ts:520-562`).
Ours holds one order — directories first, `compareNaturally` — and `WorkspaceEntry`
reads neither `size` nor `created`, so two of the reference's fields cannot be drawn
or sorted on even if a header existed. The model fields come first; the header is
cheap once they do.

### GAP-054 — Nothing puts a file into the workspace

`allowFileUploads`, `autoOpenUploads`, `maxAutoOpenSizeMB` gate
`jupyterlab/packages/filebrowser/src/upload.ts` and the listing's drag-drop; VS
Code mounts an upload act on the same surface. Ours has no path in: the VIEW intent
reaches `createNotebook` as a display *name* only — the shared file's content is
never copied (`app/src/main/java/com/jupydroid/app/Navigation.kt`) — and no picker
exists. The repair's shape is SAF (`OpenDocumentTree`) into `WorkspaceRepository`;
the reference's auto-open pair then maps onto the open-document act.

### GAP-055 — A file cannot leave the workspace from the tree

`filebrowser:share-main` (`copyShareableLink`) copies
`PageConfig.getUrl({treePath, toShare: true})` — a URL that presupposes a server the
recipient can reach, JupyterHub's shape
(`jupyterlab/packages/filebrowser-extension/src/index.ts:862-880`); VS Code's
download and copy-path sit beside it. Ours already has the seam — `DocumentSharer`
hands a document to other apps — but only an *open* document reaches it
(`app/src/main/java/com/jupydroid/app/domain/port/DocumentSharer.kt`); a row has no
act that shares, downloads, or copies a path. The repair is a row action, not new
plumbing.

### GAP-056 — A fresh listing is only ever the poll's

`filebrowser:refresh` forces `FileBrowserModel.refresh()` outside the 10 s tick —
a toolbar button and a palette entry
(`jupyterlab/packages/filebrowser-extension/src/index.ts:1604`) — and VS Code
mounts `RefreshExplorerAction` beside its refresh-on-visible. Ours polls at the
same interval and re-lists after every act of its own, but a change nobody polled
yet — a file a cell just wrote, a push from outside — waits up to the tick and
cannot be pulled forward. `ExplorerViewModel.refresh()` already re-lists
(`app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerViewModel.kt`); the
repair is a gesture that reaches it — a pull-down on the listing is the shape the
surface already suggests — not new plumbing.

### GAP-057 — Nothing creates a text file that is not Python

`filebrowser:create-new-file` takes an `ext` per kernelspec on offer and `create-new-markdown-file`
a `.md`, and the carried `fileeditor:create-new*` pair goes further — `docmanager:new-untitled`
then `docmanager:open`, so the file lands already open
(`jupyterlab/packages/fileeditor-extension/src/commands.ts:1383-1400`). Ours' New menu is exactly
three — notebook, `.py`, folder
(`app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerBar.kt`) — while
`WorkspaceFiles.createFile` already takes any extension and `DocumentOpeners` sends anything
that is not `.ipynb` to the plain file editor
(`app/src/main/java/com/jupydroid/app/DocumentOpeners.kt`): a `.md` the editor would happily open
cannot be made. The repair is a menu row, not a new op — the editor is already the fallback.

### GAP-060 — A document cannot be viewed twice

`docmanager:clone` → `cloneWidget` opens a second view on one context, split-right by default —
two scroll positions over one file
(`jupyterlab/packages/docmanager-extension/src/index.tsx:1397`); VS Code's `openToSide` answers
the same ask with a second editor group. Ours opens reveal-don't-reopen over one entry per path
(`app/src/main/java/com/jupydroid/app/NotebookBackStack.kt`), so a second view is not merely
unoffered — the stack's own rule refuses it. The repair is a clone act on the tab's menu
([ADR-0102](adr/0102-a-document-is-deleted-or-duplicated-from-its-tab.md)) plus a per-key tab that tolerates two keys for one path.

### GAP-066 — Nothing remembers a closed document

`RecentsManager` keeps two lists, `opened` and `closed`
(`jupyterlab/packages/docmanager/src/recents.ts:39-50`), and `widgetmanager` records a close on
`'close-request'` the way it records an open on `'activate-request'`
(`jupyterlab/packages/docmanager/src/widgetmanager.ts:273-286,336-403,428-441`): the running
panel's "Recently Closed" section and `recentmenu:reopen-last` both read the list. Ours records
opens alone (`app/src/main/java/com/jupydroid/app/RecordOpening.kt`) — a closed document is only
ever still in `opened`, or gone. The repair is the second list on `RecentDocumentsRepository`,
written where a document closes; the surfaces that would read it are AUD-006's and AUD-009's to
draw.

### GAP-067 — A recent is kept or cleared, never removed alone

`RecentsManager.removeRecent` drops one entry
(`jupyterlab/packages/docmanager/src/recents.ts:124-129`), the running panel's closed rows carry
it as Forget (`jupyterlab/packages/running-extension/src/recents.ts:71-75`), and VS Code's
open-Recent pick mounts a remove button on every row
(`vscode/src/vs/workbench/browser/actions/windowActions.ts:48-56`). Ours offers only
`docmanager:clear-recents`
(`app/src/main/java/com/jupydroid/app/ui/explorer/RecentsActionsMenu.kt`): one dead row in the
list cannot be dropped without dropping all ten. `RecentRow`'s stated reason — a recent carries
no per-row act because rename and delete belong to the file — was written before Forget was
weighed, and the repair is the row act it declined.

### GAP-070 — Every disk-backed state file is read on the main thread at launch

`MutableStateFlow(loadValidated())` in each `Disk*SettingsRepository` — and in
`DiskRecentDocumentsRepository`, which adds a directory `lstat` per stored row — runs inside
`AppContainer` construction on `JupydroidApplication.onCreate`
(`app/src/main/java/com/jupydroid/app/di/AppContainer.kt`,
`app/src/main/java/com/jupydroid/app/data/disk/DiskRecentDocumentsRepository.kt`): a handful of
small `readText`s plus up to `MAX_RECENTS` stats, all before the first frame, on the thread
startup is measured on. Bounded today and never yet a measured problem — the repair the day a
cold start shows up in a profile is a first read deferred to first collection.

### GAP-071 — The console prompt keeps no undo of its own

`console:undo`/`console:redo` call `editor.undo()`/`editor.redo()` on the prompt cell's editor,
enabled while its `sharedModel.canUndo()`/`canRedo()` says there is something to walk
(`jupyterlab/packages/console-extension/src/index.ts:910-985`) — the prompt's own edit history,
independent of the transcript above it. Ours' prompt is a bare `TextFieldState`
(`app/src/main/java/com/jupydroid/app/ui/console/ConsoleInputRow.kt`) — `edit { }` writes and
nothing is remembered, which is the same shape every `CodeCellField` in the notebook already has,
so the repair is editor-wide rather than console-local: an undo stack on the field both surfaces
then share.

### GAP-072 — The console's prompt has no completion

`completer:invoke-console`/`completer:select-console` are registered *inside* `console-extension`
(`jupyterlab/packages/console-extension/src/index.ts:1519-1560`): `manager.invoke` on the current
console's prompt, and the pick written back through `console:replace-selection`'s
`replaceSelection(text)` (`:1104-1130`). Ours' field already carries the machinery —
`CodeCellField.completionsAt` is a parameter with a `NO_COMPLETIONS` default, which
`ConsoleInputRow` never overrides — so the absence is the wiring alone: nothing hands the prompt
the console session's `complete_request` the way `NotebookCompletion` hands it the notebook's
(`app/src/main/java/com/jupydroid/app/ui/console/`, `ui/editor/NotebookCompletion.kt`).

### GAP-073 — Nothing runs one surface's code inside a console

`console:inject` finds a console by session path — minting one if a running session has none —
and executes the given `code` in it (`jupyterlab/packages/console-extension/src/index.ts:1294-1337`);
`notebook:run-in-console` sends the notebook's selection the same way, through the `ForeignHandler`
and `ConsoleCellExecutor` that land a foreign run in the console's transcript
(`jupyterlab/packages/notebook-extension/src/index.ts:1900-1990`,
`jupyterlab/packages/console/src/foreign.ts`, `cellexecutor.ts`); and the reply's `set_next_input`
payload writes the console's prompt. Ours has none of the three: `ConsoleViewModel.run` runs only
what `submit` typed, `KernelOutputs` maps no reply payload, and `attachConsole` shares the session
but no act reaches across to it (`app/src/main/java/com/jupydroid/app/ui/console/ConsoleViewModel.kt`).

### GAP-074 — The console carries no kernel surface of its own

The reference's console toolbar draws the kernel's name and a live status from contributed
factories, `showBanner` can paint the kernel's banner, `console:change-kernel` runs
`sessionDialogs.selectKernel`, and `console:get-kernel` is the invisible delegate that answers
`session?.kernel` for those widgets
(`jupyterlab/packages/console-extension/src/index.ts:1338-1380`). Ours' console bar carries only
the actions menu (`app/src/main/java/com/jupydroid/app/ui/console/ConsoleScreen.kt`): the session
object already answers `changeKernel` — the notebook's own picker calls it — but nothing on a
console reaches it, and an attached console only follows the notebook's rebound through
`rebindIfMatches`.

### GAP-075 — A console's end frees nothing

`console:shutdown` ends the session and leaves the console open; `console:close-and-shutdown`
asks, then shuts and disposes (`jupyterlab/packages/console-extension/src/index.ts:1186-1255`) —
and `SessionContext.dispose` releases the client connection either way
(`jupyterlab/packages/apputils/src/sessioncontext.tsx:697`). Ours' console surface has no end act
at all — a minted console's kernel can only die from a Running row — and removing the `Console`
entry releases neither socket nor session: `disconnect` is only `NotebookKernel.close`'s, so the
`consoleSession` holder keeps the orphaned session — and its kernel — alive past the tab
(`app/src/main/java/com/jupydroid/app/Navigation.kt:146`). The repair must tell minted from
attached: a naive close-time `disconnect` would close an attached console's *shared* socket out
from under its notebook, which is why this is recorded rather than patched.

### GAP-076 — A console's session cannot be renamed

`console:rename` is `InputDialog.getText` → `session.setName` — a `PATCH api/sessions` `name`
write that the running panel then shows
(`jupyterlab/packages/console-extension/src/index.ts:1257-1292`). Ours' `KernelSessions` has no
name op — `running`, `shutdown`, `ended`, `rebound` are the whole surface — and a `Console` key's
`title` is minted once (`app/src/main/java/com/jupydroid/app/domain/port/KernelSessions.kt`,
`app/src/main/java/com/jupydroid/app/Console.kt`). The repair is a `setName` on the port first;
the act has somewhere to land only after.

### GAP-077 — No console on a subshell

`notebook:create-subshell-console` builds a console whose session talks on a *subshell* the
kernel spawns — so a run lands while the main shell is busy — gated by `commsOverSubshells`
(`jupyterlab/packages/notebook-extension/src/index.ts:5461-5473`,
`jupyterlab/packages/apputils-extension/schema/kernels-settings.json`). Nothing on ours' wire or
in `KernelGateway` names a subshell — `execute` addresses the session's one shell channel — so
the command has nothing to mint on.

### GAP-078 — The restart dialog always asks

`sessionDialogs.restart`'s confirm carries a "Do not ask me again." checkbox that writes
`kernelPreference.skipKernelRestartDialog`, and `sessionDialogs.json`'s setting of the same name
skips the confirm outright
(`jupyterlab/packages/apputils/src/sessioncontext.tsx:1493-1540`,
`jupyterlab/packages/apputils-extension/schema/sessionDialogs.json`). `RestartDialog` has no
checkbox and no preference stands behind it — a restart agreed to once is asked about again every
time.

### GAP-079 — No searchable surface over the running lists

`running:show-modal` opens a `Dialog` holding `SearchableSessions` — a `FilterBox` that flattens
every running section (open tabs, kernels, recently closed, terminals) into one filtered list,
arrow keys walk the matches and `getValue` clicks the active row
(`jupyterlab/packages/running-extension/src/index.ts:190-209`,
`jupyterlab/packages/running/src/index.tsx:999-1206`). Ours' `RunningSidePanel` lists the same
sections but offers no filter, and the shell carries no command palette or quick-open for the
equivalent to hang on
(`app/src/main/java/com/jupydroid/app/ui/shell/RunningSidePanel.kt`). The repair is a filter
field over the two server lists plus the back stack — `RunningPanelState` and `openTabs`
already hold everything it would match.

### GAP-080 — A new document cannot join a running kernel

`running:kernel-new-console` mints a console whose `SessionContext` opens on
`kernelPreference: {id}` — the already-running kernel, not a fresh one — and
`running:kernel-new-notebook` hands `notebook:create-new` the same id
(`jupyterlab/packages/running-extension/src/kernels.tsx:204-247`). The wire half already exists:
`KernelChoice.Running(kernelId)` writes `{"kernel": {"id": …}}` on `POST api/sessions`, and the
notebook's own kernel picker reaches it for a *change*
(`app/src/main/java/com/jupydroid/app/domain/port/KernelChoice.kt`,
`app/src/main/java/com/jupydroid/app/domain/model/KernelPicker.kt`). What nothing offers is the
mint: `mintConsole` and `createNotebook` always open a session on a new kernel, and no Kernel
Sessions row carries "New Console for Kernel" or "New Notebook for Kernel"
(`app/src/main/java/com/jupydroid/app/ui/launcher/LauncherViewModel.kt`,
`app/src/main/java/com/jupydroid/app/ui/shell/RunningSidePanel.kt`). The repair is a per-row
affordance feeding the session's `kernelId` into session start — which `attachConsole` is not:
it binds to the notebook's *own* session, not an arbitrary running kernel.

### GAP-083 — A folder cannot open a terminal at itself

`terminal:open-folder-in-terminal` is a directory's context-menu item delegating to
`terminal:create-new` with `cwd` (`jupyterlab/packages/terminal-extension/src/index.ts:128-163`).
The wire half already exists here — `TerminalGateway.open(cwd)` takes the directory and the bar's
"+" already passes `browsedDirectory` (`Navigation.kt`) — but `ExplorerScreen`'s long-press menu
on a directory row offers only Rename and Delete. The repair is the row's own item feeding its
`cwd` to `openNewTerminal`.

### GAP-084 — A shell's end goes unmarked

`closeOnExit` (schema default true) closes the tab when the pty exits
(`jupyterlab/packages/terminal/src/widget.ts`); ours keeps the pane standing on the last screen —
defensible on touch — but `TerminalPaneUiState.endedReason` is written on every `Ended` and
*nothing reads it*: no banner, no status, no difference a user can see between a shell at a prompt
and a dead one (`app/src/main/java/com/jupydroid/app/ui/terminal/TerminalPaneViewModel.kt`,
`TerminalPaneScreen.kt`). The repair is the marked end — drawing the reason the way the
reference's auto-close makes the end obvious — before `closeOnExit` itself is even a question.

### GAP-085 — A soft reset lands nowhere

`CSI ! p` is DECSTR, the soft reset: Termux routes `ESC_CSI_EXCLAMATION` + `p` to `reset()`
(`terminal-emulator/TerminalEmulator.java:669-675`) and JediTerm's `'p'` arm calls
`reset(false)` - terminfo's `rs2`, which `reset` and `tput reset` emit, is this sequence. Ours
routes `!` into `EscapeParser`'s `UnsupportedIntermediateByte` state, which consumes the
sequence and does nothing (`app/src/main/java/com/jupydroid/app/terminal/`). The machinery is
not missing - `TerminalScreen.reset` exists and `ESC c` reaches it - only the `!` entry point
is. The repair is one route and one test, not a feature.

### GAP-086 — The cursor's shape never changes

`CSI Ps SP q` is DECSCUSR, cursor shape (block/underline/bar, blinking/steady): Termux keeps
`mCursorStyle` for the renderer to read (`TerminalEmulator.java:871-893`) and JediTerm carries
`CursorShape` end to end. Ours swallows the sequence with every other unclaimed intermediate
byte, and no cursor-shape state exists anywhere - neovim's `guicursor` and readline's vi-mode
send it per mode and ours always draws the block. The repair is a field on the emulator plus
the canvas reading it - the draw half belongs with the view's cursor work.

### GAP-087 — A program's mouse reporting is set and never read

`CSI ? 1000`/`1002`/`1004`/`1006` turn mouse tracking on, and both references own the encoder
that follows: Termux's `sendMouseEvent` (X10-style and SGR replies, behind
`isMouseTrackingActive`) and JediTerm's `emulator/mouse/` package (modes 1000-1003, formats
XTERM/XTERM_EXT/URXVT/SGR). Ours stores the four mode bits (`DecMode`) exactly as upstream -
and nothing reads them: no encoder, no consumer, no route to `TerminalGateway.send`. A TUI
asking for mouse events gets silence. The repair is two halves: the protocol encoder this
package lacks, and the pointer-event reach that feeds it, which is the view task's read.

### GAP-088 — The key table encodes a fraction of itself

`KeyHandler.getCode`'s table is F1-F12, Insert/ForwardDel, SysRq/Break, the numpad with its
application-keypad variants, `transformForModifiers`'s `CSI 1;Psm` modified keys, Shift+Tab's
`ESC [ Z`, Ctrl+Space's NUL - and `getCodeFromTermcap`, the ~40-entry reverse map `+q` DCS
replies consult. JediTerm's `TerminalKeyEncoder` carries the same breadth. Ours'
`terminalKeystroke`/`applyModifierLatches` are byte-exact for what they cover - arrows and
Home/End in both DECCKM states, PageUp/PageDown, Tab, Escape, Ctrl+A-Z, the ctrl/alt latches -
and cover nothing else (`app/src/main/java/com/jupydroid/app/ui/terminal/`). The repair widens
the table; the extra-keys row already lands its taps here, so nothing downstream changes.

### GAP-089 — A batch-redraw hint is ignored

JediTerm's `2026` is synchronized output: `SynchronizedOutput` buffers the stream between the
`CSI ? 2026 h` begin and the `l` end, then flushes - contour's BSU/ESU spec, written so a
full-screen app repaints without tearing. Neither Termux nor ours carries the mode; output
paints as it arrives, which degrades gracefully. The repair is the mode bit plus a bounded
buffer - worth doing only if a TUI's flicker is ever seen, since the ignore is already what
xterm-family terminals without 2026 do.

### GAP-090 — A scrolled-back view has no momentum, wheel, keys or thumb

Termux's `GestureAndScaleRecognizer` turns a fast drag into `onFling` -> `Scroller.fling` with
`computeScroll` decay, `onGenericMotionEvent` scrolls a mouse wheel three rows a notch, its key
dispatch answers Shift+PageUp/PageDown with full-screen scrolls, and `awakenScrollBars` draws a
thumb while the transcript is long (`termux-app/terminal-view/`); JediTerm's `TerminalPanel`
carries the same chrome as a real `JScrollBar` plus wheel. Ours has the drag and nothing else:
`detectTerminalScrollDrag` -> `TerminalPaneViewModel.scrollBy` moves whole rows and release
stops dead, so a 1000-line transcript is a hundred finger strokes away
(`app/src/main/java/com/jupydroid/app/ui/terminal/TerminalPaneScreen.kt`,
`TerminalPaneViewModel.kt`). The repair is the fling driver feeding `scrollBy` - whose return
contract already reserves it ("so a caller driving this from a fling... can stop its own
deceleration cleanly at a clamped boundary") - before the wheel, key and thumb flavours.

### GAP-091 — Reverse video is stored and never drawn

`CSI ? 5 h/l` is DECSET 5: Termux's `isReverseVideo` feeds `TerminalRenderer.render`'s
`reverseVideoHere` XOR on every run plus a foreground-coloured canvas fill, so the whole screen
inverts. Ours stores the same bit in `DecMode.REVERSE_VIDEO` and `TerminalCanvas` never reads
it - `GAP-087`'s stored-never-read class again, and one JediTerm shares (its
`TerminalMode.ReverseVideo` is set by `JediEmulator` and `TerminalPanel` has no branch either).
A program emitting `? 5 h` repaints nothing. The repair is one resolved-colour swap at
`GlyphStyle`'s boundary, read off the emulator's mode bit.

### GAP-092 — A run is drawn at cell pitch even when the font disagrees

Termux's `drawTextRun` measures each run's ink and, when it disagrees with `mFontWidth *
columns` by more than 1%, `canvas.scale`s the run into the cells it was measured for - the
run-boundary condition itself widens on `fontWidthMismatch`
(`termux-app/terminal-view/.../TerminalRenderer.java`). Ours draws every run at the grid's cell
pitch unscaled (`app/src/main/java/com/jupydroid/app/ui/terminal/TerminalCanvas.kt`).

**Repaired.** The shipped font disagrees with a whole-pixel "X" in two ways. A run steps 14.81 px
where the cell was counted at 15, so the last glyph of a 77-column line was drawn 14 px left of its
cell; `terminalCellMetrics` returns the pitch the glyphs are drawn at, as Termux's `mFontWidth`
stays a float, and the grid, a press and a selection's bounds are counted from it
(`TerminalCellMetricsTest`, `TerminalGridSizeTest`). And the monospace family holds no block or
box-drawing code point, so a TUI's frame glyphs come from a fallback whose advance is 0.708 em
against the cell's 0.600 em; `TerminalCanvas.drawRow` ends a run where a code point's advance
disagrees with its columns, and `drawIntoColumns` scales that run into the cells it occupies
([ADR-0219](adr/0219-a-runs-glyphs-are-scaled-into-the-cells-they-were-measured-for.md)).

### GAP-094 — A markdown file has no rendered preview

`markdownviewer:open` opens a `.md` in the 'Markdown Preview' factory — the same pipeline a
markdown *cell* renders through, mounted as a document (`markdownviewer-extension/src/index.ts:122-230`).
JupyterLab's file editor still wins a plain tap (`fileeditor-extension` registers `defaultFor:
['markdown']` "so it outranks the defaultRendered viewer"), but the preview exists to be asked
for — and `handle-local-link` lands on it. Ours renders `MarkdownDocument` only inside a
notebook cell; a `.md` in the explorer opens `FileEditorScreen`'s text field, the same as every
other suffix (`app/src/main/java/com/jupydroid/app/DocumentOpeners.kt`). `markdownviewer:trust`
has nothing to mark without it. The repair is a rendered view — `RichText` over the file's own
`MarkdownDocument` parse is already the whole pipeline — mounted as a second way to look at the
document, with the settings (`fontFamily`/`fontSize`/`lineWidth`/`hideFrontMatter`) decided
when it is built.

### GAP-095 — An HTML file never renders: no viewer, nothing to trust

`htmlviewer:trust-html` toggles `allow-scripts` on a deliberately weak sandbox — the
`HTMLViewer` iframe carries `allow-same-origin` and nothing else — and the viewer is
`defaultFor: ['html']`, so a `.html` tap in the reference renders the file
(`htmlviewer-extension/src/index.tsx:113-208`). Ours opens it as editable source text: no
iframe, no sandbox, no scripts — `HtmlDocument`'s dropping subset is what `text/html` *outputs*
parse through, and no document ever reaches it (`app/src/main/java/com/jupydroid/app/html/`).
The trust question itself is answered by construction — nothing rendered can execute — so the
repair is the viewer decision first: whether a document surface that draws rendered HTML (under
ADR-0039's no-WebView rule, that means the `HtmlDocument` subset, not an iframe) is wanted at
all; only if it can run something does a trust act exist to gate it.

### GAP-096 — Math never typesets, so there is no equation to copy or scale

`mathjax:clipboard` and `mathjax:scale` sit on a context menu `schema/plugin.json` mounts on a
`.MathJax` node — a node only `MathJaxTypesetter.typeset` creates
(`mathjax-extension/src/index.ts:135-196`). Ours typesets nothing: `MarkdownDocument` has no
math node to map, so `$…$` draws as literal text in cells, and `text/latex` outputs fall
through `RenderedOutput`'s ranking to the bundle-keys line
(`app/src/main/java/com/jupydroid/app/markdown/MarkdownDocument.kt`,
`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt`). The repair is the
typesetter itself — the `ILatexTypesetter` plug and the `text:latex` renderer are the rendermime
half's read — and the two commands are context-menu rows once a rendered equation exists.

### GAP-097 — An image file has no viewer

`imageviewer:*` is eight transform acts — zoom, rotate, flip, invert, reset — over an
`ImageViewer` that `defaultFor` claims `.png`/`.jpeg`/`.gif`/`.bmp`/`.webp`
(`imageviewer-extension/src/index.ts:203-304`). Ours has no image document surface: a `.png`
tap lands in `FileEditorScreen`, whose read refuses a file that is not UTF-8, so the tab says why
the image is not shown and offers no field
(`app/src/main/java/com/jupydroid/app/domain/port/FileNotTextException.kt`,
[ADR-0091](adr/0091-a-file-that-is-not-utf-8-is-refused-by-the-text-read.md)).
That was the first of the repair's two steps, and it took the corrupting edit away. What is left is
the second: the viewer the eight acts mutate.

### GAP-098 — A CSV/TSV file has no grid viewer, and no line to jump to

`csv:go-to-line`/`tsv:go-to-line` open a number dialog into `CSVViewer.goToLine`, one per
delimiter, beside a `CSVDelimiter` toolbar pick and a `searchprovider.ts` registration that
makes the grid searchable (`csvviewer-extension/src/index.ts:219-412`). Ours opens both as
plain text in `FileEditorScreen` — which *can* land on a line: `reveal: MatchedLine` scrolls a
search result to it (`app/src/main/java/com/jupydroid/app/ui/fileeditor/`). What is missing is
the reach — nothing asks for a line — and the grid viewer itself. The search-registration half
is `GAP-036`'s family. The repair splits the same way: a go-to-line reach is small and could
serve every text file, while the parsed grid is a bigger, separable decision.

### GAP-099 — A mermaid diagram never renders, so its source has nothing to be copied from

`mermaid:copy-source` copies the diagram source a `MERMAID_CODE_CLASS` node keeps, off a
context menu on a rendered `RenderedMermaid` (`mermaid-extension/src/index.ts:80-102`). Ours
has no rendered mermaid anywhere: a ` ```mermaid ` fence in a markdown cell draws as a plain
code block, and `text/vnd.mermaid` outputs fall through `RenderedOutput` like every unlisted
mime (`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt`). The source *is* on
screen in the fence — but verbatim, not as a diagram with a menu on it. The diagram surface —
the mime factory, the markdown-fence processor, the `.mmd` document widget — is the rendermime
half's read; the copy reach itself would still need `GAP-017`'s selection story even then.

### GAP-100 — A cell's output cannot be viewed twice

`notebook:create-output-view` mounts `ClonedOutputArea` — a second widget over the same cell's
output *model*, split-bottom, live-updating, disposed with the notebook
(`notebook-extension/src/index.ts:1751-1824`, `:5603-5630`). Ours draws outputs inline and only
inline: `CellOutput` is a domain list `CellOutputsView` renders in place, with no
model/surface split a second view could share (`app/src/main/java/com/jupydroid/app/ui/editor/CellOutputsView.kt`).
The repair is the model split first — an output area object a second pane could subscribe to —
before any "view for this output" reach exists.

### GAP-102 — `image/svg+xml` never draws, trusted or not

The reference's only unsafe standard renderer besides JavaScript: `svgRendererFactory` rank 80,
`safe: false`, and `renderSVG` inlines the sanitized `<svg>` — or draws "Cannot display an
untrusted SVG" where the bundle is not trusted
(`jupyterlab/packages/rendermime/src/factories.ts:58-60`, `renderers.ts`). Ours has no SVG arm at
all: the mime falls through `RANKED_MIME_TYPES` to the bundle's `text/plain` or the keys line
(`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt`). The repair needs a decode
path Compose can draw — a vector-drawable or coil-svg decoder — and an answer to the trust
question the `safe: false` marks, since an inlined foreign `<svg>` is script-carrying markup.

### GAP-108 — A JSON payload prints its mime key, not a tree

`json-extension`'s `RenderedJSON` ranks `application/json` and the three json-lines mimes at 0 —
outranking `text/html` — into a collapsible tree honouring `metadata.expanded` and `root`
(`jupyterlab/packages/json-extension/src/index.tsx:29-136`). Ours keeps the structured value —
`MimeBundle` holds the `JsonObject` — and never looks at it: `RANKED_MIME_TYPES` misses it and
the last resort prints the keys
(`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt:65`). The repair is a
`RenderedOutput` variant over the `JsonObject` and a lazy expandable tree; `CellOutputsView`
already scrolls, so the payload has somewhere to grow.

### GAP-109 — Media has no surface — pdf, audio, video

`pdf-extension` renders `application/pdf` at rank 100
(`jupyterlab/packages/pdf-extension/src/index.ts:132-133`), the sanitizer's whitelist admits
`<audio>`/`<video>` tags, and the media extensions mount document widgets for each format. Ours
answers each the same way it answers a `.png`: an `application/pdf` bundle prints its keys, the
tags flatten out of `HtmlInlines`'s subset, and `.pdf`/`.mp3`/`.mp4` files open as a tab that
says the file is not UTF-8 text and offers no field — the refusal a `.png` gets, with no factory
to claim the file first (`app/src/main/java/com/jupydroid/app/DocumentOpeners.kt`,
[ADR-0091](adr/0091-a-file-that-is-not-utf-8-is-refused-by-the-text-read.md)).
The repair is a per-format surface decision — viewer or external-intent hand-off — now that no edit
can be saved over the bytes.

### GAP-110 — A Vega or Vega-Lite spec never draws

`vega5-extension` ranks its four mimes — `application/vnd.vega.v5+json` and vegalite v3 through
v6 — at 57, above `text/markdown`, and `RenderedVega` draws the spec through vega-embed
(`jupyterlab/packages/vega5-extension/src/index.ts:175-224`). Ours prints the keys; `altair`'s
`chart.show()` lands as `application/vnd.vegalite.v5+json` beside a `text/plain` that says only
`VegaLiteChart(...)`. The repair has no in-idiom precedent — there is no Compose Vega — and
likely resolves to a spec-to-canvas mapper for the common marks or an ADR declining the family.

### GAP-114 — An execute result gets no `Out[n]` prompt

Every `execute_result` is wrapped by `OutputPrompt` bound to the model's `executionCount`, so the
left column carries `Out[7]` beside what the cell produced
(`jupyterlab/packages/outputarea/src/widget.ts:895-909`, `tokens.ts`). Ours puts the count on the
input side only — `executionLabel`'s `[n]:` — while the result's own number round-trips through
`execution_count` without ever drawing (`CellOutput.ExecuteResult` holds it;
`app/src/main/java/com/jupydroid/app/ui/editor/CellOutputsView.kt` never reads it). The repair
is a prompt beside each execute-result row; the count already arrives.

### GAP-116 — An execute reply's `payload` never lands

A reply carrying `payload` entries routes each by `source` — `page` opens the pager for `%page`
and `?`-help, `set_next_input` rewrites the cell, `ask_exit`/`edit` round out the list
(`jupyterlab/packages/outputarea/src/widget.ts:_onExecuteReply`). Ours never reads `payload`:
`KernelOutputs.isReplyFor` checks the message's identity and the reply's content is dropped — an
IPython `?`-help or `%page` payload vanishes entirely. The repair reads the payload list off the
reply and routes `page` to a surface — the console transcript being the in-app precedent for
where long help text lives.

### GAP-117 — A `raises-exception` tag never reaches `stop_on_error`

`OutputArea.execute` reads the cell's `tags` metadata and sends `stop_on_error: false` when
`raises-exception` is among them, so a notebook whose cells are expected to raise — a test suite
— runs to the end (`jupyterlab/packages/outputarea/src/widget.ts`; the tag is nbformat's
convention). Ours sends `stop_on_error: true` unconditionally
(`app/src/main/java/com/jupydroid/app/data/space/JupyterMessage.kt:107`), and `runCells` breaks
on the first raise — the tag is preserved by `PreservedJson` but never read. The repair reads
the tag list where the execute request is built.

### GAP-118 — A malformed notebook is never told apart

The server validates every notebook twice — `nbformat.validate` on the read path and again on the
save path, `capture_validation_error` catching the exception so `validate_notebook_model` can put
`"Notebook validation failed: …"` into the response, and a read that cannot parse is renamed
`.invalid` rather than lost (rootfs `jupyter_server/services/contents/manager.py`,
`filemanager.py`; `nbformat/v4/nbbase.py`). Ours has no check: a notebook missing `cells` fails
the decode outright, an output without `output_type` drops silently at `toDomainOutput`, and a
structural break is indistinguishable from an empty document. The repair is a read-side
validation pass whose finding surfaces the way `model["message"]` does.

### GAP-007 — The execution stall is parked, not closed

Reproducible and understood as far as the frames go; the request never reached the kernel, and the
server's own log cannot say why ([CLOSED-005](research/closed-questions.md)). Everything needed to
restart the investigation is in [`research/execution-stall.md`](research/execution-stall.md).

### GAP-120 — No searchable surface reaches the acts

`apputils:activate-command-palette` opens `ICommandPalette` — the sidebar widget it registers at
rank 300 or its modal form — which lists every command the registry holds and executes the one a
typed search picks (`jupyterlab/packages/apputils-extension/src/palette.ts`). Ours has no command
registry for a palette to search: every act is a named call wired to its own reach point —
`NotebookBar`, `KernelMenu`, `NotebookActionsMenu`, the rail, the bars — so an act the user cannot
find is answered only by knowing where it lives
(`app/src/main/java/com/jupydroid/app/ui/editor/NotebookBar.kt`). The same absence owns the
`apputils:run-first-enabled`/`run-all-enabled` machinery, which is a dispatch over registered
command ids. The repair is not necessarily a palette — any surface that enumerates the closed act
set and executes a pick.

### GAP-121 — A document cannot be shown without its chrome

`application:toggle-presentation-mode` flips `labShell.presentationMode`, withdrawing the side
areas, the activity bar and the menus so the current document is the window
(`jupyterlab/packages/application-extension/src/index.tsx`). Ours collapses the side area to its
rail (`SidePanel.chosen`) but nothing withdraws the rail, the tab strip or the document's own
bars — the chrome-free state has no reach
(`app/src/main/java/com/jupydroid/app/SidePanel.kt`,
`app/src/main/java/com/jupydroid/app/ui/shell/MainAreaTabStrip.kt`). The repair is a read/present
state that hides shell chrome and leaves by the way it entered.

### GAP-122 — No way to jump to a line on any document

`editmenu:go-to-line` delegates to the current widget's `goToLiners` registration — the file
editor's go-to-line scroll and the CSV viewer's `csv:go-to-line`/`tsv:go-to-line` dialogs
(`jupyterlab/packages/mainmenu-extension/src/index.ts`,
`csvviewer-extension/src/index.ts`). Ours can *land* on a line — `reveal: MatchedLine` carries one
from a search result into either editor — but nothing asks for a number: no reach exists on
`FileEditorScreen`, and the grid half is `GAP-098`'s
(`app/src/main/java/com/jupydroid/app/ui/fileeditor/FileEditorScreen.kt`,
`app/src/main/java/com/jupydroid/app/Navigation.kt`). The repair is a reach — a jump dialog or
row — that mints the `MatchedLine` the landing machinery already reads.

### GAP-123 — No property inspector surface

`property-inspector:show-panel` activates `jp-property-inspector` — a side-area widget whose
registered providers draw the current widget's properties
(`jupyterlab/packages/application-extension/src/index.tsx`). Ours has no inspector and no
widget-property surface at all: a document's metadata shows only where the document itself shows
it (`app/src/main/java/com/jupydroid/app/SidePanel.kt`). The repair is a `SidePanel` entry, or
per-kind property rows, when a provider has something to show.

### GAP-124 — No minimap or virtual scrollbar

`viewmenu:show-minimap` delegates to `editorViewers.toggleMinimap`, whose only registration is
`notebook:toggle-virtual-scrollbar` — the scrollbar that draws a miniature of the whole document
(`jupyterlab/packages/mainmenu-extension/src/index.ts`, `notebook-extension`). Ours scrolls the
cell list on its own scrollbar with no miniature; the overview is the table of contents instead
(`app/src/main/java/com/jupydroid/app/SidePanel.kt`). The repair is a density-scaled overview rail
on the notebook's scroll surface — the same gap the carried `notebook:toggle-virtual-scrollbar`
id will cite.

### GAP-125 — A markdown cell never sits beside its own rendering

`notebook:toggle-render-side-by-side-current` flips `renderingLayout` to `'side-by-side'` —
source on the left, rendered output on the right, `jp-mod-sideBySide` dividing them at the
`sideBySideOutputRatio` `notebook:set-side-by-side-ratio`'s dialog persists
(`jupyterlab/packages/notebook-extension/src/index.ts`, `notebook/src/widget.ts`). Ours renders a
markdown cell or edits it, never both at once (`app/src/main/java/com/jupydroid/app/ui/editor/`).
The repair is a second layout on the markdown cell — a source pane beside the rendered one,
with a divider a persisted ratio would own.

### GAP-126 — No fold exists inside a cell's source

`codeFolding` mounts `foldGutter()` — fold regions *inside* one editor's text, off by default
(`jupyterlab/packages/codemirror/src/extension.ts`). Ours folds cells (`CellFolds`,
`CollapsedCell`, `HiddenCellsRow`, and `GAP-016`'s all-cells pair is the same level), but
nothing inside a field: a long function in a cell cannot collapse its own body
(`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`). The repair is a fold model
over the field's own layout — the per-line positions `LineNumbers.kt` already computes.

### GAP-127 — No invisible character is ever drawn

`highlightWhitespace`, `highlightTrailingWhitespace` and `highlightSpecialCharacters` mount
CM's whitespace/special-character marks — the last on by default — so a stray control character
or a trailing space shows as a mark (`jupyterlab/packages/codemirror/src/extension.ts`). Ours
hands the platform font the raw text: `HighlightTransformation` styles syntax and nothing
renders invisibles (`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`). The
repair is a decoration pass over the text — an `OutputTransformation` beside the syntax
highlighter.

### GAP-128 — The field draws nothing past its gutter and its text

`rulers`, `highlightActiveLine` and `scrollPastEnd` mount a column guide, a caret-line wash and
room below the last line (`jupyterlab/packages/codemirror/src/extension.ts`; `scrollPastEnd` is
already `null` for inline/cell editors, so the file editor is where its half lives). Ours:
`CodeCellField`'s decorations are the gutter, the squiggles and the search marks — the caret's
line draws nothing, no column is ruled, and `FileEditorScreen`'s scroll stops at the last line
while its gutter ignores `lineNumbersShown`
(`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`,
`app/src/main/java/com/jupydroid/app/ui/fileeditor/FileEditorScreen.kt`). The repair is a
`drawBehind` layer beside `lineNumbers` for the first two, content padding for the third, and
the settings flag reaching the file editor's field.

### GAP-129 — The caret's own affordances are the platform's

`cursorBlinkRate` (1200 ms default) and `dropCursor` set the caret's blink and the drop marker a
text-drag shows (`jupyterlab/packages/codemirror/src/extension.ts`). Ours: `BasicTextField`'s
caret blinks at the platform's rate with no slot for a knob, and selected text cannot be
drag-moved — cut/paste through the platform menu is the only move
(`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`). The repair is a caret
controller where Compose gives one a home, and a drag-move gesture over `TextFieldState`'s own
edit.

### GAP-130 — No font family is reachable

`apputils:change-font` writes the `*-font-family` `cssOverrides` keys — registered at
`themesplugins.ts` and never mounted: no `execute`, palette item or menu reaches it, so the
settings editor is its only surface even upstream
(`jupyterlab/packages/apputils-extension/src/themesplugins.ts`, `apputils/src/thememanager.ts`).
Ours fixes `FontFamily.Monospace` in `codeTextStyle` and `JupydroidTypography` for the rest — no
picker, no override field (`app/src/main/java/com/jupydroid/app/ui/editor/EditorTheme.kt`). The
repair is a `fontFamily` on the settings models and a chooser row.

### GAP-131 — Nothing is localised

`translation` is `EditorState.phrases` — the string table a locale replaces — and `trans.__()`
wraps every label the chrome draws (`jupyterlab/packages/codemirror/src/extension.ts`,
`apputils-extension`). Ours writes English literals in every label
(`app/src/main/java/com/jupydroid/app/ui/`, `theme/`). The repair is a string-resource layer and
a locale the model picks.

### GAP-132 — No styled scrollbar exists to theme

`apputils:theme-scrollbars` flips the `theme-scrollbars` setting: `data-jp-theme-scrollbars`
plus `scrollbar.raw.css` while the theme asks
(`jupyterlab/packages/apputils-extension/src/themesplugins.ts`). Ours draws no scrollbar chrome
at all — Compose scrollables show the platform's transient indicators, and the terminal's
missing scroll chrome is `GAP-090`'s own record (`app/src/main/java/com/jupydroid/app/`). The
repair is a scrollbar indicator on the scroll surfaces, before a styled one has anything to
colour.

### GAP-133 — Settings have no raw or portable form

`settingeditor:open-json` opens the `JsonSettingEditor` — the user-settings JSON edited raw —
and `settingeditor:import`/`export` round-trip an `overrides.json` through a file
(`jupyterlab/packages/settingeditor-extension/src/index.ts`). Ours persists each `*Settings`
model as JSON under `filesDir` — `DiskEditorSettingsRepository` writes `editor-settings.json`
(`app/src/main/java/com/jupydroid/app/data/disk/DiskEditorSettingsRepository.kt`) — but nothing
in-app shows or edits it raw, and there is no import or export. The repair is an advanced mode on
`SettingsScreen` over the files the repositories already write, which carries the portability
pair with it.

### GAP-134 — No keymap exists to edit

`shortcuts:add-keybinding`/`edit-keybinding`/`delete-keybinding`/`reset-all`/
`toggle-selectors` drive the keybindings editor, and `apputils:display-shortcuts` tabulates the
current widget's bindings (`jupyterlab/packages/shortcuts-extension/src/index.ts`,
`apputils-extension/src/index.ts`). Ours has no keymap at all: the input surface is a soft
keyboard, and `SymbolRow` is the fixed edit-mode key row standing where the reference's
selector-bound shortcuts do
(`app/src/main/java/com/jupydroid/app/ui/editor/SymbolRow.kt`). The repair presupposes a
keyboard with keys to bind — a binding model plus the editor to write it — so this gap sits
behind any hardware-keyboard story rather than beside it.

### GAP-135 — No help or about surface

`help:about` is the About dialog, `help:jupyter-forum` opens Discourse, and `help:open` runs a
URL in a new tab — the help links and the release-notices banner both ride on it
(`jupyterlab/packages/help-extension/src/index.tsx`). Ours has no help surface of any kind:
no About, no links, no banner (`app/src/main/java/com/jupydroid/app/ui/`). The repair is an
about/help entry — the row `SettingsScreen` would carry or a dialog — plus the URL-open act the
links would share.

### GAP-136 — Licenses are unviewable

`apputils:licenses` opens the Licenses widget over the server's `licensesUrl`,
`licenses-refresh` re-inits its model and `license-report` downloads the report; the `help:`
trio are deprecated forwards to the same ids
(`jupyterlab/packages/apputils-extension/src/licensesplugin.ts`,
`help-extension/src/index.tsx`). Ours shows no license surface anywhere — and the command is
inert even upstream on this stack, since `licensesUrl` is a page-config the Lab server
extension writes and bare `jupyter_server` does not. The repair is both halves: a license
manifest for the shipped Space plus the surface that lists it.

### GAP-137 — A notification is an event, never an entry

`apputils:notify` toasts a message and files it in `Notification.manager`;
`update-notification`/`dismiss-notification` mutate an entry by id, and
`display-notifications` opens the centre popup on the status bell
(`jupyterlab/packages/apputils-extension/src/notificationplugin.tsx`). Ours draws transient
reports where their owners are — `ExportReportSnackbar`, `SaveFailureBanner`,
`SearchReplaceReport` (`app/src/main/java/com/jupydroid/app/ui/`) — shown once and gone, with
no store to update or dismiss and no centre to open. The repair is a notification model plus a
surface that lists it; the owner-drawn messages are its producers, not its replacement.

### GAP-138 — Nothing prints

`apputils:print` asks `Printing.getPrintFunction(currentWidget)` and the browser prints what
the widget returns (`jupyterlab/packages/apputils-extension/src/index.ts`). Ours has no print
reach on any surface — the adjacent act is `NotebookExport`'s convert-and-share
(`app/src/main/java/com/jupydroid/app/ui/editor/NotebookExport.kt`), which writes a file rather
than rendering the view. The repair is Android's `PrintManager` over a rendered document, or
the nbconvert PDF the share sheet already knows how to carry.

### GAP-139 — Workspaces are unnamed and singular

`workspace-ui:*`'s ten acts manage named, URL-keyed layout snapshots — create, clone, rename,
delete, open, reset, import, export, save, save-as — over `IWorkspacesModel` and
`IWindowResolver` (`jupyterlab/packages/workspaces-extension/src/commands.ts`). Ours has one
unnamed workspace: the persisted `OpenDocuments`/`NotebookBackStack` model is the whole layout
memory (`app/src/main/java/com/jupydroid/app/`), and §1's out-of-scope list already names
`workspaces`. The repair is a workspace model — named roots, each with its own open set — which
is a larger shape change than any single command on it.

### GAP-140 — Logs have no in-app window

`logconsole:open` toggles the `LogConsolePanel`, and `add-checkpoint`/`clear`/`set-level` act
on its `ILogger` ring (`jupyterlab/packages/logconsole-extension/src/index.tsx`,
`logconsole/src/logger.ts`). Ours sends kernel and server logging to `run/jupyter_server.log`
and logcat — ADR-0009's recorded answer — and §1 names `logconsole` itself out of scope. What
is missing is the window: an in-app reader over the same stream, with the ring's checkpoint and
level. The repair is a log panel reading the file the launcher already writes.

### GAP-142 — A restored console composes nothing

`RetainedConsole` holds the Console's `NotebookKernelSession` for as long as the activity's
retained scope lives — a session cannot round-trip a Bundle — so the saveable `Console` key
survives a process death and the session it draws from does not
(`app/src/main/java/com/jupydroid/app/RetainedConsole.kt`). The restored entry composes no
`ConsoleScreen`: a blank pane under a live tab title. A relaunch of the activity alone keeps the
session ([ADR-0092](adr/0092-open-documents-survive-the-activitys-relaunch-in-its-retained-scope.md)). JupyterLab's console tracker
restores by reconnecting to the kernel session the key names. The repair is reattach-by-name
through `KernelGateway`'s session list, or dropping the restored key with the stack entry that
names it.

### GAP-144 — A refused import or terminal open lands nowhere

`importTitle`'s `createNotebook` and the explorer's `openNewTerminal` both ride a bare
`runCatching` — a refused mint is no document and no message
(`app/src/main/java/com/jupydroid/app/Navigation.kt`'s import effect,
`DocumentOpeners.kt:93`). The launcher's own card mint already has the arm these two lack —
`LauncherViewModel.error` carries a refused launch onto the card — and a tab's refused rename
has its "Rename Error" dialog (`app/src/main/java/com/jupydroid/app/ui/shell/MainAreaTabStrip.kt`).
The repair is one failure surface the shell already owns (the snackbar the transient reports use),
not new machinery.

### GAP-145 — A Space cannot be duplicated

`ContainerManager.duplicateContainerAsync` copies the whole `xuser-<id>` directory under a fresh
id and names it "<name> (copy)" — the reference's cheap way to fork an environment before
changing it (`container/ContainerManager.java:127-161` in the winlator clone). Ours' port offers
`spaces`/`create`/`rename`/`delete` and no copy act
(`app/src/main/java/com/jupydroid/app/domain/port/SpaceRepository.kt`), and the contract test
already names the copy the reference makes — `twoSpacesMayShareAName` cites `duplicateContainer`
as the reason a name is a label, never a key. The repair is a `duplicate` op beside `create`:
mint the id, copy the dir, write the config — the disk half `deleteRecursively`'s inverse, under
`JD-002`'s surface once it exists.

### GAP-146 — No per-Space launch entry carries its own overrides

A winlator container's `.desktop` files are its launch entries, and each `Shortcut`'s
`[Extra Data]` section overrides the container's own run config — graphicsDriver, dxwrapper,
wincomponents, screenSize — read in place of it at launch (`container/Shortcut.java`,
`XServerDisplayActivity.java:205-218` in the winlator clone). Ours has no launch-entry concept at
all: the document-open path is the only entry into a Space, and a per-entry override bag exists
nowhere — `SpaceConfig.extra` could carry one and nothing writes it
(`app/src/main/java/com/jupydroid/app/domain/model/SpaceConfig.kt`). The nearest shape the
backlog already owns is `JD-005`'s notebook→Space binding; what overrides a single entry's run
is unowned.

### GAP-147 — A Space's size is never measured

`StorageInfoDialog` answers "how big is this container" — `FileUtils.getSizeAsync` over its
`drive_c`, its cache and the global cache (`contentdialog/StorageInfoDialog.java` in the winlator
clone), one of the five verbs on the per-row popup. Ours had no `du`-shaped measure anywhere and no
figure beside the delete decision the Spaces home exists for. `SpaceSizes` now answers it
(`app/src/main/java/com/jupydroid/app/domain/port/SpaceSizes.kt`): `DiskSpaceSizes` walks
`files/spaces/<id>` off the caller's thread and sums `st_size` over its regular files, a link
weighed as nothing and never followed, so the image, the workspace and the scratch are one reading
(`sizeTreeUnlinkingLinks`, `app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeSize.kt`). The
row draws it on the id-and-age line — `base · Yesterday · 955.8 MB` — as a snapshot read when the
row appears and again after an act on that Space, never a stored or polled figure
([ADR-0204](adr/0204-a-spaces-size-is-a-reading-off-its-own-tree-drawn-on-its-row.md)). The walk is
stat-bound: base's 41,902 regular files summed to 1,002,268,826 B in about two seconds, where
`du -b -s` read 1,025,570,959 B because it also charges each directory entry, and `du -sk`
1,105,736 KiB of allocated blocks — the figure a delete would free, rather than the one the row
draws.

### GAP-148 — A Space's interpreter is written, never selected

`Container.wineVersion` does work twice: it picks which `container-pattern-<ver>.tzst`
provisions the directory at create, and which installed wine `rootFS.setWinePath` serves at
launch (`container/ContainerManager.java:110-111,247-269`, `XServerDisplayActivity.java:188-191`
in the winlator clone). Ours' `SpaceConfig.pythonVersion` round-trips through `config.json` and
nothing consults it — `BaseSpaceInstaller.INTERPRETER_PATH` is
`usr/bin/python$BUNDLED_PYTHON_VERSION`, the build-time constant
(`app/src/main/java/com/jupydroid/app/data/disk/DiskSpaceRepository.kt`,
`app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt`). The field is honest
today — exactly one Python exists — and inert by construction: a hand-edited
`"pythonVersion": "3.13"` would report a version no Space runs, because the runtime never reads
it. The repair is either a real per-Space interpreter story (a second Python in the image, or a
selection read of the field) or dropping the field until one exists.

### GAP-149 — A rootfs is one blob; no part of it versions alone

`GeneralComponents.Type` enumerates seven installable parts — box64, turnip, dxvk, vkd3d,
wined3d, soundfont, an adrenotools driver — each with builtin copies in the asset folders,
downloaded versions under `installed_components/<type>/` listed by `index.txt` manifests, and
`DefaultVersion` pins to fall back on (`core/GeneralComponents.java`, `core/DefaultVersion.java`
and `installable_components/` in the winlator clone). A part can be replaced, upgraded or
uninstalled without touching the image, and `SettingsFragment` picks the version. Ours ships one
blob: `rootfs-arm64-v8a.tzst` is the only artifact and `BUNDLED_ROOTFS_VERSION` the only version,
so a busybox rebuild or a `jupyter_server` bump costs a whole-image rebuild, a version bump and a
full re-extract. The blob is also why the reinstall story stays simple — there is nothing to
upgrade but the whole — and per-part archives would reopen it: each part would need its own stamp
and its own answer to the cascade question the audit's findings already record for `pkgs/`.

### GAP-150 — A Space's scratch dirs are never cleared

`XEnvironment.startEnvironmentComponents` clears `files/tmp` on every run and
`setupXEnvironment` clears the rootfs's own `tmp` — the component sockets
(`tmp/.X11-unix/X0`, `.sound/`, `.virgl/`, `.vortek/`) and `shm/` live there, so a dead env's
sockets and scratch never collide with the next start (`xenvironment/XEnvironment.java:55-58`,
`XServerDisplayActivity.java:490`, `xconnector/UnixSocketConfig.java:8-13` in the winlator
clone). Ours cleared exactly one prefix — `JupyterRuntimeFile.clear` removes `jpserver-*.json`
so a stale file never advertises a dead port — and nothing else: `spaces/base/tmp` was the
Space's `TMPDIR`, where `sigsys.log` appended unbounded and kernel `ipykernel_*` scratch landed,
and `run/` kept `kernel-*.json` connection files a hard-killed server never reaped
(`app/src/main/java/com/jupydroid/app/data/space/JupyterRuntimeFile.kt`,
`JupyterServerLauncher.kt`, `SpaceRuntime.kt`). The repair widened `clear`'s reach to the
launcher's own `run/` residue and then to the Space's `tmp/` at the next start — the same moment
the reference picks, not a new lifecycle act ([ADR-0203](adr/0203-a-spaces-scratch-is-emptied-at-every-start.md)).

### GAP-151 — "Every port gets a `Fake…`" is produced, never refused

§5.3's rule is answered by a `diff` over two sorted listings — the `domain/port/` interfaces
against `data/fake/Fake*.kt` — and the lists match today. Nothing refuses when they stop
matching: the same hole `GAP-006` measured for §5.4's rules, one table earlier, repaired there by
an `ArchitectureGuardTest` arm. The repair here is the same arm asserting the two listings
equal, not a new mechanism.

### GAP-152 — A driver, its flow and its evidence keep the same name by hand

Every `*-driver.sh` writes `FLOW="$ROOT/.maestro/<stem>.yaml"` and `EVIDENCE="$ROOT/evidence/<stem>"`
from its own stem, and nothing checks the three agree — `check_driver_isolation` holds the
seeding, targeting and width arms only. The lockstep is the index `ADR-0001`'s sweep leans on
(the retired-doc gate reads `*-driver.sh` names for their flows' step codes), so a mis-spelled
`EVIDENCE` orphans a flow's frames silently.

### GAP-153 — 213 shell scripts and no shellcheck

jupyterlab's `lint` composite ends in `jlpm shellcheck` over its scripts (`package.json` in the
jupyterlab clone). Ours ships 213 `*.sh` under `scripts/` — the drivers already carry
`# shellcheck source=` pragmas for `java-home.sh` and `maestro-run.sh`, so the annotations exist
and the runner does not — and a quoting or `set -u` hazard lives until a run hits it rather than
a commit.

### GAP-154 — No file carries a licence header, and nothing asks for one

vscode's `build/hygiene.ts` refuses a source file without its copyright block and jupyterlab's
`license-header.yml` writes headers back onto PR branches. Ours states no header posture
anywhere — `ADR-0018` covers the licences of *transcribed* code, not whether our own files
announce one — so the question was never taken, not taken and answered.

### GAP-155 — Import cycles are ungated inside the packages the layer rules leave free

vscode's `build/lib/checkCyclicDependencies.ts` walks the module graph for cycles. Ours is one
module, so the reference's shape cannot exist here — but `ArchitectureGuardTest` gates direction
*between* packages, and a cycle *within* `ui/` or `data/` has no arm at all.

### GAP-156 — One `<string>` and no i18n machinery

`check-i18n.yml` keeps jupyterlab's translatable surface extractable. Ours holds a single
`<string>` in `values/strings.xml` and the rest of the UI text is literals in `ui/` — a check
would have nothing to read. What is absent is the machinery *and* a written posture: single-locale
is a fact, not a recorded decision.

### GAP-157 — Sixteen URLs in docs, none checked

jupyterlab's `check-external-links.yml` runs maintainer-tools' `check-links` over its docs.
Ours cites upstream specs, issues and sources by URL across `docs/` and `AGENTS.md` and nothing
verifies they still resolve — a dead spec link reads exactly like a live one.

### GAP-158 — No spell-check

jupyterlab's `spell-check.yml` gates its docs prose. Ours has no analogue — the surface is the
same `docs/`+`AGENTS.md` tree the citation gates already read, and a typo ships until a human
reads it.

### GAP-159 — Flaky runs are cleared, never counted

`galata-flakiness-report.yml` tracks the reference's UI-test flake rate across runs. Ours clears
a stuck *system* ANR dialog per driver (`scripts/clear_system_anr.py`,
`scripts/system_anr_dialog.py`) — a per-run rescue, not a rate — so a flow that fails one run in
ten is invisible between greens.

### GAP-160 — The committed `gradle-wrapper.jar` is trusted, not verified

termux's `gradle-wrapper-validation.yml` runs the official checksum action over the committed
wrapper. Ours executes the jar it ships — `gradlew`, and `scripts/gradlew-jbr` through every
Gradle hook — with no checksum step.

### GAP-161 — There is no pipeline; the commit hooks are the whole gate

Every reference but winlator runs its checks in CI — jupyterlab's ~30 workflows, vscode's
hygiene and cyclic-dependency pipelines, IntelliJ's Qodana, the termux/jediterm/vscode-jupyter
build-and-test workflows. Ours gates at commit time locally — `pre-commit install` is opt-in by
the framework's design — and at step time on a device (AGENTS.md's evidence gates). The tiering
is deliberate: seconds-scale gates at the commit, a device at the step. What is absent is the
backstop: nothing refuses a clone that never installed the hooks or a `git commit --no-verify`,
and the measures in `scripts/` run wherever a human happens to run them.

### GAP-163 — An animated GIF draws its first frame

JupyterLab draws an `image/gif` output as an `<img>`, which plays it
(`jupyterlab@7f0e690 packages/rendermime/src/renderers.ts`, `renderImage`). Ours decodes it with
`BitmapFactory`, which returns the first frame only, so an animation draws still
(`app/src/main/java/com/jupydroid/app/ui/editor/CellOutputsView.kt`, `OutputImage`). The repair is
`ImageDecoder` and its `AnimatedImageDrawable`, with a painter Compose can draw a drawable through.

### GAP-164 — An image's `unconfined` is not read

`unconfined: true` in an image's per-mime metadata adds `jp-mod-unconfined`, which lifts the
`max-width: 100%` cap (`max-width: none`), so a wide image draws at its own width past the column
(`jupyterlab@7f0e690 packages/rendermime/src/renderers.ts`, `renderImage`; `style/base.css`).
`IPython.display.Image(unconfined=True)` sends it. Ours caps every image at the column
([ADR-0086](adr/0086-an-image-draws-at-its-metadata-width-in-dp-capped-at-the-column.md)), because an
output area here has no horizontal scroll to give an unconfined image.

### GAP-165 — An image's `needs_background` is not read

An output's `needs_background: "light"` or `"dark"` adds `jp-needs-light-background` or
`jp-needs-dark-background`, which paints a backdrop behind a transparent image drawn for the other
theme (`jupyterlab@7f0e690 packages/rendermime/src/widgets.ts`, `RenderedImage.render`;
`renderers.ts`, `renderImage`). Ours draws the image on the output surface as it is
(`app/src/main/java/com/jupydroid/app/ui/editor/CellOutputsView.kt`, `OutputImage`). Nothing in the
shipped rootfs emits the key, so no output here asks for it yet.

### GAP-166 — An image's alt text is not its content description

`IPython.display.Image(alt=...)` sends `alt` in the image's per-mime metadata (the shipped rootfs's
`usr/lib/python3.12/site-packages/IPython/core/display.py`, `Image`). JupyterLab's `renderImage` sets
no `alt` from it; vscode sets one from its own `metadata.vscode_altText` key (`vscode@3f3380c6
extensions/notebook-renderers/src/index.ts`, `getAltText`). Ours names every image "Cell image
output" (`app/src/main/java/com/jupydroid/app/ui/editor/CellOutputsView.kt`, `OutputImage`), so
TalkBack reads the same words for every image. The repair reads `alt` into the content description and keeps
the generic one when there is none.

### GAP-167 — A task-list item draws no checkbox

marked's `gfm: true` draws `- [x] done` and `- [ ] todo` as list items led by a checked or an
unchecked box (`jupyterlab@7f0e690 packages/markedparser-extension/src/index.ts`), and commonmark-java
ships the same as `commonmark-ext-task-list-items`. Ours wires the table, strikethrough and
autolink extensions and not that one (`app/src/main/java/com/jupydroid/app/markdown/MarkdownDocument.kt`),
so the brackets stay in the item's text. A list item is a list of blocks
(`app/src/main/java/com/jupydroid/app/richtext/RichBlock.kt`) with nowhere to hold a checked state. The
repair adds the extension, a checked state on the item and a box where its bullet draws.

### GAP-169 — A paired inline HTML tag in a markdown cell drops its mark

commonmark hands inline HTML over one tag at a time, so `a <b>bold</b> word` reaches
`MarkdownDocument` as two `HtmlInline` nodes around a text node. The text stays and both tags drop, so
the word draws unbolded. Only a void `<img>` converts on its own
([ADR-0088](adr/0088-an-html-block-in-a-markdown-cell-renders-as-an-html-output.md)). JupyterLab and
VS Code draw the mark through the browser. Jewel matches the open and close tags across the nodes
between them (intellij-community@406a27a8
`platform/jewel/markdown/core/.../processing/html/MarkdownHtmlInlinesConverter.kt`). That is the repair.

### GAP-170 — An HTML block's `align` is dropped

`<p align="center"><img …></p>`, the usual way a README centres a logo, draws its image at the start
of the line: `HtmlDocument` reads no attribute of a `p`, `div` or heading, and `RichBlock` has no
alignment for one. JupyterLab's sanitizer keeps `align` on `p`, `div` and `h1`-`h6`
(jupyterlab@7f0e690 `packages/apputils/src/sanitizer.ts`, `allowedAttributes`), so the browser centres
it. A table cell already carries a `CellAlignment`
(`app/src/main/java/com/jupydroid/app/richtext/RichBlock.kt`). The repair gives a paragraph and a
heading one too.

### GAP-175 — No surface lists the built-in extensions or switches one off

JupyterLab's plugin manager lists every loaded plugin and its extension manager toggles each
extension on and off (jupyterlab@7f0e690 `packages/pluginmanager-extension/src/index.ts`,
`packages/extensionmanager-extension/src/index.ts`). Here the extensions built into the APK and
their panels are a list in the composition root, `AppContainer.sidePanelContributions`
(`app/src/main/java/com/jupydroid/app/di/AppContainer.kt`), and nothing on screen shows it. An
extension cannot be turned off without a new build. Installing one from a package index stays out,
because no code arrives at runtime ([ADR-0104](adr/0104-extensions-are-compile-time-modules-against-an-extension-api.md)).
The repair is a list of the built-in extensions with an enable switch on each, and a disabled
extension's panels left off the rail.

### GAP-179 — A program in a Space loses its network while the app is behind another

A program a terminal runs, such as `opencode auth login`, is a child of the app's process, under
proot (`app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt`), so it has the app's uid
and whatever network the app has. On SM-X216B on 2026-10-19, Open on the link the login printed
brought Chrome to the front. About 7 s later the platform logged `InetDiagMessage: Destroyed live tcp
sockets for uids={<app uid>}`, and a second after that `FreecessHandler: freeze com.jupydroid.app`.
That is Samsung's freezer for a cached background app. opencode's poll for the device code then
failed with "Failed to authorize: Unable to connect", the same on two runs. Earlier, `opencode
console login` failed the same way when approved from a browser that covered the app ("Could not
reach POST https://opencode.ai/console/auth/device/token", opencode 1.19.3), and succeeded from a
pop-up window that left the app on screen. A sign-in that waits while the user is in the browser, as
every device flow does, cannot finish on this tablet.

Claude Code's sign-in fails the same way, by both of its routes. This is the native `claude`
2.1.310 that `@agentclientprotocol/claude-agent-acp` 0.97.0 bundles
(`node_modules/@anthropic-ai/claude-agent-sdk-linux-arm64-musl/claude`), run as `claude auth login`
in base's terminal on SM-X216B on 2026-10-27.
- **Callback route.** With Chrome full screen over the app, the browser reached the CLI's
  `localhost` callback and showed "You're all set up". The CLI then printed
  `Login failed: getaddrinfo EAI_AGAIN platform.claude.com`, on two runs.
- **Paste route.** After coming back from the browser, the code typed at "Paste code here if
  prompted >" never reached the prompt, by `adb shell input text` or by Maestro's `inputText`.

Neither is the terminal's fault, nor Claude's. With the app kept in front, a code typed into the
same prompt was answered (`Login failed: Request failed with status code 400` for a bogus one, so its
DNS resolved too). Bytes also reached a plain `read` and a `stty raw` reader in the same terminal.
With Chrome opened over the app as a freeform window (`am start --windowingMode 5`), the callback
route printed `Login successful.` and wrote `~/.claude/.credentials.json`.

So, until this gap is repaired, a person signing Claude in has to keep the app on screen. The
pop-up does that; a full-screen browser does not, and the CLI's error does not say why. This is the measured cost of
[ADR-0075](adr/0075-several-spaces-run-at-once-each-with-its-own-server.md)'s "no foreground
service". Termux keeps its sessions in one, with a notification
(termux-app@3df69d1d `app/src/main/java/com/termux/app/TermuxService.java`, `startForeground`), which
keeps its process out of the cached state a freezer acts on. The repair starts by measuring whether a
foreground service, held while a terminal or a kernel is running, keeps a Space's sockets alive
behind the browser on this tablet, and revisiting ADR-0075 on what that measures.

### GAP-180 — Turning to two panes focuses the side panel's text field and raises the keyboard

On SM-X216B, with Search or Chat filling the pane in portrait and nothing focused, a turn to landscape
ends with that panel's `EditText` focused and `dumpsys input_method` reading `mInputShown=true`. Search's
field is at the panel's top, so the keyboard only covers the main area. Chat's input is at the panel's
foot, under the keyboard, with "Ask the agent" still at y 636–663 dp in the window's hierarchy. A panel
chosen beside two panes, with the Launcher tab showing at one, comes back unfocused. So the focus
comes from the one-pane composition being rebuilt as the two-pane one, not from the rail or More. No
reference was compared yet. The repair starts by finding which node asks for focus as the side pane
recomposes.

### GAP-181 — A Space stops under an open, idle terminal, and the tab it leaves drops what is typed

On SM-X216B on 2026-10-24, after a fresh install, `scripts/opencode-in-a-space-driver.sh` ran
its probe in base's terminal. The probe ended at about 14:16, and the app stayed in front with that
terminal tab open and idle. At 14:25, `ps -A` held only `com.jupydroid.app` for the app's uid: no
`libproot.so`, no `jupyter_server`, no `sh`. The app's process was the same one started at 14:14:42
(`am_proc_start`), with no `am_kill` after it. The tab still drew the probe's last output and a
prompt. Maestro's `inputText` and `adb shell input text` each typed into it, and nothing appeared.
Opening a new terminal from the Launcher started base again (`libproot.so`, `jupyter_server`, `sh`
and a kernel, all children of the same app process). The tab came back as a fresh prompt, but
`touch typed-ok` typed into it never created the file. After `launchApp` with `stopApp: true` and a
new terminal, the same command created `typed-ok`, and the terminal took input from then on.

The server's own rule should keep it up. jupyter_server's `shutdown_no_activity` returns while
`extension_manager.any_activity()` is true, and jupyter_server_terminals' `current_activity()` returns
the open terminals (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`,
`jupyter_server_terminals/app.py`, in the shipped rootfs). `IdleServerStopper`
(`app/src/main/java/com/jupydroid/app/data/space/IdleServerStopper.kt`) acts only once the app has
stopped, and it counts an open terminal as activity. What stopped base was not captured: the server
log and logcat were not read before the relaunch. The repair starts by reproducing it with both
captured. The tab should then either keep its shell or say it ended and offer to start a new one.

### GAP-182 — The instrumented suite does not run clean on the dev36 emulator

On 2026-10-27, the whole `androidTest` suite was run on `dev36` alone. It was installed with
`adb -s` and run with `am instrument`, so the tablet's install was left alone. Its result is not a
gate anyone can trust yet, for four reasons:

1. **The headless emulator crashed mid-suite.** `emulator -avd dev36 -no-window` aborted inside
   `EditorTopBarTest` with `qemu-system-x86_64-headless: … lvp_device.c:2507: VkResult
   lvp_GetMemoryFdKHR(…): Assertion '*pFD >= 0' failed`. No later class ran. With
   `-gpu swiftshader_indirect`, 264 tests in `com.jupydroid.app.ui.shell` ran to the end.
2. **`TabCloseSiblingsTest` fails at HEAD as well.** `closeAllOtherTabsLeavesThePressedTabAlone`
   and `closeTabsToRightClosesOnlyTheTabsAfterThePressedOne` find no "Close All Other Tabs" or
   "Close Tabs to Right" node. They fail the same way on a build of the commit before the change
   being tested.
3. **About a dozen tests fail on window size or layout.** These ran before the crash, and none of
   them was re-run at HEAD:
   - `DeletedTabTest` (both)
   - `LauncherAutoCreateTest.closingTheLastDocumentRefillsTheMainAreaAtTwoPanes`
   - `MultiDocumentNavigationTest` (two)
   - `OpenDocumentMarkingTest` (two)
   - `RecreatedPathTabTest`
   - `RenamedTabBeneathTest`
   - `SpacesHomeNavigationTest.anImportOpensInsideTheWorkspace`
   - `TabStripRecreationTest` (three)
   - `TerminalPaneScreenTest.theTerminalShrinksByRoughlyOneKeyboardsWorthOfRowsNotTwo`
   - `ConsoleInputRowTest.theInputFieldFillsMostOfTheRowRatherThanItsOwnIntrinsicWidth`
   - `CellOutputImageTest.anImageTooLargeToDrawWholeDrawsShrunkToTheColumn` (`expected:<600.0>
     but was:<320.0>`)

   The emulator's display was 320×640 (`setDisplayActiveConfig: id:0, 320x640`).
4. **Window-focus flakes.** `ChatSidePanelTest.aQuestionSentAppearsWithTheAgentsAnswerBeneathIt` and
   `SidePanelBarTest.backClosesTheRailWithoutActing` failed with Espresso's
   `RootViewWithoutFocusException` from `closeSoftKeyboard`, then passed when re-run alone.

The repair starts by running the classes in items 2 and 3 at HEAD with `-gpu swiftshader_indirect`,
to split real defects from tests that assume a wider window. Each one is then either fixed or marked
for the window it needs.

### GAP-183 — The rootfs ships OpenSSL and zlib below their fixed revisions

grype, reading a syft SBOM of `rootfs-arm64-v8a.tzst` on 2026-10-27, matched `libcrypto3` and
`libssl3` 3.3.7-r0 to 3 Critical and 9 High advisories each. All are fixed in 3.3.7-r1 or -r2. It
also matched `zlib` 1.3.2-r0 to one High, fixed in 1.3.2-r1. These are reachable from the network:
pip and every kernel's HTTPS go through this OpenSSL, and zlib inflates what they download.
`sqlite-libs` 3.48.0-r4 matches 3 High with no fixed version yet, and its inputs are files the
Space's own uid writes. The repair starts by rebuilding the image from `tools/rootfs/Dockerfile` with
the Alpine packages upgraded, then re-running grype on the new SBOM. sqlite is read again then.

### GAP-184 — The rootfs's Python packages lag their fixed versions

The same scan matched six pinned packages in `tools/rootfs/requirements.lock`, each with a fixed
release: `tornado` 6.5.7 (three High, fixed in 6.5.8 and 6.5.9), `jupyter-server` 2.20.0
(GHSA-c3mw-737p-c7g2, fixed in 2.21.0), `certifi` 2026.7.22 (Critical), `nbconvert` 7.17.1,
`setuptools` 70.3.0 and `black` 26.5.1. tornado and jupyter-server serve the loopback port that every
app holding INTERNET can reach. jupyter-server's advisory logs a token-bearing `Referer` on a 5xx,
and that token is the port's one barrier. certifi is the trust store for every HTTPS request a Space
makes. The repair starts by bumping those pins and rebuilding the image, with tornado and
jupyter-server first.

### GAP-185 — The APK carries jsoup and commons-lang3 below their fixed versions

osv-scanner finds two vulnerable versions on `releaseRuntimeClasspath`. One is `org.jsoup:jsoup`
1.23.1 (GHSA-65r4-943x-97jj, fixed in 1.23.2), whose flaw is an out-of-memory error in
`XmlTreeBuilder`. The other is `org.apache.commons:commons-lang3` 3.16.0 (GHSA-j288-q9x7-2f5v, fixed
in 3.18.0), whose flaw is recursion in `ClassUtils.getClass`. Neither is reachable today. HTML enters
only through `Jsoup.parseBodyFragment` (`app/src/main/java/com/jupydroid/app/html/HtmlDocument.kt`),
nothing calls `Parser.xmlParser`, and nothing in our source calls `ClassUtils`. The repair is a
version bump for jsoup and a constraint for the transitive commons-lang3, with both lockfiles and
`gradle/verification-metadata.xml` rewritten as
[ADR-0123](adr/0123-dependencies-are-locked-strict-and-verified-by-sha256.md) orders.

### GAP-187 — zstd-jni's native library is linked without full RELRO

MobSF's binary analysis of the debug APK reads `libzstd-jni-1.5.7-9.so` with no RELRO on arm64-v8a
and partial RELRO on the three other ABIs. The other prebuilt in the APK,
`libandroidx.graphics.path.so`, has full RELRO on every ABI. The library comes prebuilt inside
`com.github.luben:zstd-jni`. The repair starts by reading the newest release's ELF and, if it is
the same, by raising the linker flag upstream.

### GAP-188 — Tracked evidence carries server tokens, and no gate refuses one

gitleaks over all 1399 commits found 532 matches in 80 files, all under `evidence/` and all still
tracked. Each one is a server's `--IdentityProvider.token`, copied with a server log, a runtime file
or a process list. Every token is random per run and grants nothing once its server stops, but
`scripts/check_device_secrets.py` has no class that would refuse a live one. The repair starts by
giving that gate a token class, and by adding these files to the scrub list for the history rewrite.

### GAP-189 — The import filter is BROWSABLE, so a web page can start an import

`MainActivity`'s `VIEW` filter on `content://` carries `BROWSABLE`, which Chrome requires before an
`intent:` URL on a web page may launch an activity. One tap on a page therefore starts an import of a
`content://` URI the page chose. The app reads that URI with its own identity, including its own
unexported `…exports` provider. [ADR-0124](adr/0124-the-import-filter-is-not-browsable.md) decides
that the category goes. The repair starts in `app/src/main/AndroidManifest.xml`, and its demo opens a
downloaded `.ipynb` from the browser and from My Files.

### GAP-190 — An imported document is read whole into memory, with no bound

`ContentResolverSharedDocumentReader.readBytes` reads the shared stream with `readBytes()`, so a
provider that serves a large or endless stream exhausts the app's heap before the import can refuse
it. `termux-app@3df69d1` `FileReceiverActivity.saveStreamWithName` copies 4 KiB at a time to disk
instead. The repair starts by bounding the read and refusing what exceeds the bound with a message
that names the size. A notebook that large is not one the editor could open anyway.

### GAP-191 — The MCP port mints a session for a caller without the token

`jupydroid_mcp_bearer.BearerTokenMiddleware` refuses every MCP *message* without the server's bearer,
`initialize` included. FastMCP's stateful HTTP transport has already made a session by then. On the
tablet, a tokenless `initialize` gets 200 and an `mcp-session-id`, and that id is served a `GET` SSE
stream and a `DELETE` (`fastmcp/server/http.py`, `auth=None` routes every method). No tool and no
data is reached, but any app holding INTERNET can mint sessions without limit and hold their streams
open. The repair starts by refusing at the HTTP layer, before the session manager runs, as
https://github.com/jupyter-ai-contrib/jupyter-server-mcp/issues/25 proposes. Then it extends
`tools/rootfs/mcp_bearer_probe.py` to the `GET` and `DELETE`, and rebuilds the image.

### GAP-192 — A killed server's runtime files are never removed

A server stopped by a kill removes nothing from `run/`. The tablet held 17 servers' worth:
`jpserver-<pid>-open.html` (a token-bearing URL), `jpserver-mcp-<pid>.json` and kernels' HMAC-keyed
connection files. Every file is `0600` and every token in them is dead, so the cost is a directory
that grows without bound. Upstream prunes only a dead `jpserver-<pid>.json`, lazily, in
`list_running_servers` (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`). `ServerApp.no_browser_open_file`
is not configurable, so the `-open.html` is written regardless. The repair is clearing a Space's `run/`
before its server starts.

### GAP-193 — Nothing on screen says how to leave a Space for the Spaces list

Reported on the published build, on a phone: once inside a Space there is no easy, intuitive way back to
the Spaces screen. The route exists but is the end of an unwinding, not a control: `Navigation.kt` roots
the back stack at `SpacesHome`, and the main area's up button reads "Back to Spaces" only when the
Spaces list is what lies beneath the current screen (`upDestinationLabel`, `MainAreaTabStrip.kt`). With
documents open the arrow goes to the previous tab or the explorer first. Not measured: what a first-time
user sees on a phone from each surface, how many taps the route takes, and how VS Code and IntelliJ name
the act of leaving a workspace. The repair starts there, and ends in one entry that is visible from every
surface of a Space, with a test that it is.

### GAP-194 — A line's diagnostic and its breakpoint share a touch target

Reported on the published build, on a phone: on a code cell's line that carries a language-server
warning or error and a breakpoint, the breakpoint's circle draws over the diagnostic's icon. A tap meant
to read the diagnostic's message sets a breakpoint, and a tap on the breakpoint to remove it opens the
diagnostic's message instead, so the breakpoint stays. The source states two columns, a breakpoint dot "in
its own column" and a diagnostic's "mark column" (`LineNumbers.kt`, `rememberGutterMetrics`, `gutterPress`),
so the overlap is a case the geometry does not cover, found by a person and not yet reproduced here. The
repair starts by reproducing it at a phone's width on a line holding both, red test first on the gutter's
metrics. Two references for the shape of the answer: JupyterLab gives the breakpoint a gutter of its own
(`jupyterlab@7f0e690680a7 packages/debugger/src/handlers/editor.ts:231`, `cm-breakpoint-gutter`), and VS
Code draws a breakpoint in the glyph margin (`vscode@3f3380c668d0
src/vs/workbench/contrib/debug/browser/breakpointEditorContribution.ts`) while its markers contribution
sets no glyph-margin decoration (`glyphMargin` finds nothing under `contrib/markers`): a diagnostic is a
squiggle in the text. A suggestion to weigh, not a decision: keep the breakpoint in its own column and
make the squiggle (`DiagnosticSquiggles.kt`) the place a tap reads the message, so each tappable area has
one meaning.

### GAP-195 — A package installed with `%pip` is sometimes not importable in the next cell

Reported on the published build: after `%pip install <package>` in one cell, an `import` in the cell
below sometimes says the package was not found, and selecting the kernel again makes it work.
**Measured on the tablet** (SM-X216B, 2026-11-20, `PipImportProbeDeviceTest`): it is the path, not
the import system's cache. `site.addusersitepackages` adds the user site only when the directory
already exists (`usr/lib/python3.12/site.py`: `if ENABLE_USER_SITE and os.path.isdir(user_site)`),
the image ships no `pkgs/` at all, and `SpaceDirs.ensure` creates `pkgs` but not the
`lib/python3.12/site-packages` under it. A kernel started before the Space's first install therefore
has `user_site_on_path: False`, and the install that creates the directory runs in a subprocess that
never re-runs `site`. The same interpreter still fails after `importlib.invalidate_caches()` and
imports once the path is appended; a second interpreter imports it without the append, which is the
restart the reporter used. "Sometimes" is the Space that had an earlier install. IPython's `%pip`
(`IPython/core/magics/packaging.py`) names the workaround and repairs nothing. `JD-077` owns the
repair; a package whose release files fit no wheel the kernel's platform takes is the install
explanation's case (`PipInstallExplanation`), not this.

### GAP-197 — Adding a cell, the most repeated notebook act, is only a row in a long menu

Reported on the published build: adding a cell means opening a cell's "⋮" menu and finding the row among
many; VS Code offers two buttons for it. Read against the source, the report holds. The only insert
controls are five rows of a cell's menu (`addingItems`, `CellActionItems.kt`: "Insert code above",
"Insert code below", "Insert markdown below" and the two heading rows), beside the move, duplicate,
change-type, merge and split rows. The notebook's bottom bar (`NotebookBar.kt`) holds Run all, Interrupt,
Restart, Restart and run all and Kernel actions, and nothing that adds a cell. The parity ledger marks
`notebook:insert-cell-below` `present` through that menu and has no row for any of the controls below.

What the references do, read in their code:

- **VS Code** (`vscode@3f3380c668d0`) registers a "Code" and a "Markdown" item in **two** menus:
  `NotebookCellBetween`, "a toolbar that appears on hover between cells", and `NotebookToolbar`, "the
  toolbar at the top of the notebook editor" (`src/vs/workbench/contrib/notebook/browser/controller/insertCellActions.ts`
  `:236-350`). `notebook.insertToolbarLocation` chooses `betweenCells`, `notebookToolbar`, `both` or
  `hidden`, and its default is `both` (`notebook.contribution.ts:1049-1062`). A hidden-while-read-only rule
  rides on `NOTEBOOK_EDITOR_EDITABLE`. Commands "Add Code Cell At Top" and "Add Markdown Cell At Top"
  cover the start of the notebook (`insertCellActions.ts:184,212`).
- **JupyterLab** (`jupyterlab@7f0e690680a7`) has two: the default toolbar's `insert` button, an `add` icon
  running `notebook:insert-cell-below` (`packages/notebook-extension/schema/panel.json`, rank 20), and a
  `NotebookFooter` after the last cell, a button reading "Click to add a cell." that selects the last
  cell, inserts below it and focuses the new one (`packages/notebook/src/notebookfooter.ts:25,47-53`,
  attached at `widget.ts:1808`). Neither needs a menu or a hover.
- **`vscode-jupyter`** (`f01d80ca0aa0`) offers `jupyter.insertCellBelow` and its siblings as key chords
  for `# %%` cells in a text editor (`package.json:155-170`), and **`colab-vscode`** (`96e23580c6a6`) adds
  one prefilled code cell after the selection from a command (`src/colab/commands/notebook.ts:65-88`).
  Neither draws a button. **IntelliJ's community tree has no notebook UI**: the only matches for an
  insert-cell search are its GUI designer's grid code.

What does not carry over: VS Code's between-cell toolbar appears on hover, and a touch screen has no
hover (the same reason `resize: vertical` was declined, ADR-0036). JupyterLab's footer and VS Code's top
toolbar show without one.

The plan, in one slice and one question left open:

1. **A footer after the last cell with two buttons, "Code" and "Markdown", always visible.** It takes
   JupyterLab's footer behaviour (select the end, insert, focus the new cell) and VS Code's pair of
   kinds. It calls `insertCellAt(cells.size, kind, "")` (`NotebookCellEdits.kt`), which already makes the new
   cell the one active cell as one undoable operation, and the new cell is scrolled into view the way
   `CellScrollTarget.kt` does for a heading. It is the only control on screen in an empty notebook, and
   absent while the notebook is read-only. The cell menu keeps its rows: the references keep the
   commands too. Red test first: an instrumented test that the footer is visible with no menu open, that a
   tap of each button appends a cell of that kind at the end and makes it active, and that it is absent
   read-only. Shown on a phone and a tablet at font scale 1.0 and 2.0 with every label whole.
2. **Open until slice 1 is on a phone: a control between cells or at the top.** Hover is not available,
   so anything between cells must be always visible or tied to the active cell, and either costs vertical
   space on a screen where space is scarce. The cost is measured on a phone before one is added.

The choice of the footer rests on a heuristic, not a measurement: an act repeated through every session
should be one tap from where the reader already is, and the end of a notebook is where they scroll to
append. How often each insert is used is not counted here.

### GAP-201 — The Chat panel gives no pointer when no harness is installed

What remains of the harness-install gap: the install itself shipped. A stopped Space's Settings
carries the catalog — OpenCode and Claude, the two personas measured to run — each row answering
installed or not by a live probe of the Space's disk, its install script expandable to the exact
bytes before Install runs them bounded with the output streaming into the row
(`SpaceHarnessesSection.kt`, `SpaceHarnessesViewModel.kt`, `domain/port/SpaceShell.kt`, ADR-0168),
and a new chat's picker lists both. What is still missing is the signpost for the person who opens
Chat first: with no persona installed the transcript's agent list is empty, so `chatControls`
(`extensions/ai/src/main/java/com/jupydroid/extensions/ai/ui/ChatControl.kt`) offers no chip —
`choosable` is `offered.isNotEmpty()` (`domain/AgentChoice.kt`) — `selectedAgent` answers null, the
question field composes disabled (`ChatPanel.kt`'s `enabled = agent != null && read`), and `askDue`
holds every question unwritten because a question to no one is answered by none. An empty chat with
a greyed-out field and no word about why. The repair is a pointer in the panel — what it says and
where it leads is its own item's design; open until the first slice is on a phone.

### GAP-202 — Keyboard focus is a pale plate at 1.14:1, not an indicator

Read on the tablet at two panes, in Dark and in Light: Tab to each of ten stops, from the rail's first item to
the Workspace header, changes one rounded plate behind the item and nothing else, at 1.14:1 to 1.15:1 against
what was there (`#191A1B` to `#242526` on a rail item, `#FAFAFD` to `#EBEBED` in Light). No outline or ring is
drawn, and the platform's high-contrast text setting does not reach it. VS Code draws `focusBorder`, a 1px
outline of `#3994BC` at 70% in 2026 Dark (3.13:1 over the side bar) and `#0069CC` in Light (5.18:1)
(`vscode@3f3380c6 extensions/theme-defaults/themes/2026-dark.json:12`, `2026-light.json:12`); IntelliJ's
`HighContrast.theme.json` sets `focusColor` `#1AEBFF` (`intellij-community@406a27a8`). [WCAG 1.4.11](https://www.w3.org/TR/WCAG22/#non-text-contrast)
holds a focus indicator to 3:1. The source overrides no indication (the only `collectIsFocusedAsState` readers
are the three cell fields, for their border) and no ADR records why the mark is that small. The repair starts
with a test that reads the indicator's contrast off a focused control in both palettes, red at 1.14:1.

### GAP-203 — An icon beside text stays the same size while the text grows to 200%

Text follows the font scale and an icon in `dp` does not, which Android does by default. Measured on the
tablet at one pane: More's rail icon is 1.20 of its label's line at 1.0 and 0.64 at 2.0, a tab's icon 0.88 and
0.44, while the notebook's `Code` label goes from 20 to 37.3dp tall and Undo, Redo and Find stay 48 x 48dp.
In the source a tab's icon is `TAB_ICON` 14dp in a `TAB_HEIGHT` 32dp row, and none of the 98 `Icon(` sites is
sized from the font. IntelliJ cannot arrive here: its UI font size is the one input to `userScaleFactor`, which
sizes icons and geometry alike (`intellij-community@406a27a8
platform/platform-impl/src/com/intellij/ide/ui/laf/LafManagerImpl.kt`, `patchLafFonts`;
`platform/util/ui/src/com/intellij/ui/scale/JBUIScale.kt`). VS Code's 16px codicons do not scale with text but
no setting scales text alone (`window.zoomLevel` moves both). The row an icon sits in already grows to hold
its label, so the one place a larger glyph clips is the fixed 32dp tab row. The repair starts with a test of
a tab at 2.0 whose icon has not outgrown its row.

### GAP-204 — The bottom bar's items are not centred on a medium window

`SidePanelBarTest.theItemsGroupInTheMiddleOnAMediumScreen` fails on `dev36` with `and the group is centred
expected:<400.0> but was:<396.6667>`: at the 800dp portrait window the group of five items, read from Files'
left edge to More's right edge, has its centre 3.33dp left of the window's, and the test allows 2dp. The same
two-test run failed the same way with the author's changes stashed, at `7df2c58e`, so a change under test did
not cause it. What is not known: the commit that first made it fail (the test was not run at an earlier one),
and which item's width moved the group. `GAP-182` does not list it: that list was run on 2026-10-27 and this
test is not in it. In the same run `backClosesTheRailWithoutActing` failed with `RootViewWithoutFocusException`
(`has-window-focus=false`), the emulator's window never taking focus, which is `GAP-182`'s kind of failure and a
separate cause. The repair starts by reading the five items' bounds on the failing build, so the 3.33dp is
attributed to an item before anything is changed; the test is the red test already, and what it then needs is
either the bar's layout or the test's expectation, decided by what the bounds show.

### GAP-205 — Tablet flows tap an empty cell at a fixed point that no longer lands on its field

`.maestro/` holds 23 `point: "1300,354"` taps across 20 flows, each meant to focus an empty code cell on the
tablet; `release-install-demo.yaml` says in its comment that the field is at `[805,334][1884,406]`. Read on
the tablet from the build of `a2d37992`, with a freshly created notebook open, the field is about
`[800,284][1895,336]` (the `uiautomator` dump and the screenshot agree), so the point is 18px below it and
lands on nothing. The flow then types into no field, `hideKeyboard` sends BACK with no keyboard up, the
notebook's tab closes and the Launcher is what is left; the flow reports "Run cell" not found, which reads as
a regression in the app and is not one: tapped by hand at the field's real position, the same cell ran on the
kernel and printed `42`. What is not known: which commit moved the field. `JD-089` replaced 20 of the 23 taps
with a tap on the field's name (`.maestro/focus-cell.yaml`, ADR-0155), each run on the tablet. The three
left, `chat-markdown-insert.yaml`, `chat-markdown-copy.yaml` (a `longPressOn` by the same name, inline) and
`delete-stops-session-demo-delete.yaml`, were converted by `JD-093`, and each driver ran green on the tablet.
The two chat flows needed opencode reinstalled in base after a rootfs bump; its sign-in had survived, and the
unchanged insert driver was red at `Insert below active cell \(no active cell\)` with the Launcher on screen.

### GAP-206 — The rootfs ships a Critical zlib CVE and seven vulnerable Python wheels on an end-of-life Alpine

Once the repository was public, the `Security` workflow ran its scans on `main` for the first time, and two
of its jobs failed on the rootfs, which the app bundles and every Space runs.

1. **`grype` over the Alpine base: one Critical.** `zlib 1.3.2-r1` is vulnerable to `CVE-2026-4738`, fixed in
   `1.4-r0` (`--only-fixed --fail-on medium`, exit 2). Grype also warns that 15 packages come from an EOL
   distribution, `alpine 3.21.9`. `tools/rootfs/Dockerfile` names `alpine:3.21` at one digest in all three
   stages (`sigsys-builder`, `busybox-builder` and the final image).
2. **`osv-scanner` over the lockfiles: seven vulnerabilities in four packages**, all in
   `tools/rootfs/requirements.lock`: `dnspython 2.9.0` (7.5, fixed in 2.9.2), `opentelemetry-api 1.45.1`
   (5.3, 1.45.2), `soupsieve 2.9.1` (four advisories, 3.1 to 7.5, whose fixed versions the scanner lists as
   2.10.0, 3.0.2 and 4.0.0) and `tornado 6.6` (3.1, 6.6.1). `main` and the branch that was merged pin the same
   versions, so the merge did not introduce them.

This is the class `GAP-183` and `GAP-184` recorded and `JD-064` closed on 2026-10-29 (the base moved to
the `alpine:3.21` that carried the fixed OpenSSL and zlib, and the wheels were pinned at their fixed
versions). Those fixes held for what was known then; these advisories were published after, which is why
the scan is a gate and not a one-off, and why this repair should also say how the next advisory reaches us
before the release it would block.

What is not known: which supported Alpine release carries `zlib 1.4-r0`, whether the rootfs's other musl-built
pieces (the busybox build, the SIGSYS shim, the wheels compiled against the base) still build and run on it, and
which of the seven are reachable from a Space. The repair starts by reading both scanners' output from a build
of the current image, then choosing the Alpine release from where the fixed `zlib` is published, in an ADR.
Python's lock is recompiled from `requirements.in` as its header says, with the hashes. The proof is an
image rebuilt from the new base whose kernel answers a cell on the tablet, and both scans green on it.

### GAP-207 — A finding's card covers the line it describes

Read off the frames of the tablet demo for a line holding a breakpoint and a finding, at 1280dp and at 800dp
(both widths agree): tapping the squiggle under `never_defined_lsp_name` opens the card, and the card's top
edge lies 12px inside the 31px line it is anchored to (pixel rows of the saved frames at density 240: the cell's
box is 55px, of which the line is 31px and the padding the rest, and the card's top is 31px below the box's top
where the line's bottom is 43px below it). It hides the lower part of `print(never_defined_lsp_name)`, its
squiggle and the lower half of the breakpoint's circle on that line; a reader cannot see the code the card is
about while it is open. The next cell's header is covered too, and any card below its line covers it. The card is `DiagnosticDetailPopup`
(`DiagnosticMarks.kt`), positioned by `CompletionPopupPosition` from the line's rect, the same provider the
completion popup uses, which is meant to float beside what it completes. Not known: whether the provider puts
the card at the line's top plus a fixed offset or at a rect the caller computes too small, whether the
completion popup covers its own line the same way, and where VS Code puts a marker's hover relative to its line
(`vscode@3f3380c6`, the hover contribution under `src/vs/editor/contrib/hover`). The repair starts by reading
those, then a test of the card's bounds against its line's, red first.

### GAP-208 — Four tablet flows fail at a step after the cell they type into

Read on the tablet with the cell focused by its name, so each flow now types, runs its cell and gets as far as
the output: `tab-reload-demo.yaml` fails at `Assert that "before\s*" is visible`, because the `notes.txt` tab
already reads `after` when it is selected after the cell rewrote the file, where the flow expects the stale text
until the reload icon is tapped (`ActiveTabReload.kt` says nothing re-reads a clean document, so either a tab
composed afresh reads the file or the flow is stale); `session-follows-rename-demo-tab.yaml` and
`recreated-path-demo-notebook.yaml` fail at `Rename file`, because a long press on a tab now opens a menu
(Close All Other Tabs, Close Tabs to Right, Rename…, Save As…, Revert to Checkpoint…, Duplicate, Delete…) where
they expect the rename dialog; `delete-stops-session-demo-delete.yaml` fails at `Tap on "Recent actions"` after
`Tap on "Files"`. `delete-stops-session-demo-overwrite.yaml` continues from the first, so it cannot be run alone.
Not known: which commits changed each of these, and how many of the flows not yet converted stop at one of them
too. The repair reads each failing frame, decides per step whether the app or the flow moved, and runs each flow
green on the tablet, which is also what proves the tap in `delete-stops-session-demo-delete.yaml` that no run reached.
`delete-stops-session-demo-overwrite.yaml`'s three taps have run and stop at the same `Recent actions` step.

### GAP-209 — Tablet drivers stop at a step after the first cell, on a pixel

Read on the tablet with the first cell focused by its name. `input-prompt-demo-answers.yaml` types, runs and
answers the first cell (`Name? Ada`, `hi Ada`), then inserts a second cell and taps `point: "1300,620"` for its
field, which is at about `[800,520][1895,573]`: the point is 47px below it, nothing is typed, the empty cell runs
(`[2]: ran in 0.1 s`) and the flow fails at `Assert that "Input prompt" is visible`. 18 `point: "1300,N"` taps with
`N` other than 354 stand in 13 flows, each after a cell that is not the first. Three more drivers stop at
one: `display-update-demo-driver.sh` at `1300,539` (all three sources land in cell 1, which raises `SyntaxError`),
`output-caps-demo-driver.sh` at `1300,524` (the same) and `ansi-colour-demo-driver.sh` at `1300,625` (the empty
second cell runs, `[2]:`, and `blue` never appears). `text-output-link-demo-driver.sh` once stopped in part 2
after the link tap, where `back_to_app` read `com.android.chrome` still resumed ten seconds after BACK; it did not
again in five consecutive runs on the tablet (parts 2, 3 and 5 each read Chrome after the tap and this app after BACK,
the driver exiting 0 with its last assertion on the saved notebook), so that one is closed as not reproduced rather than
repaired; if it returns, the first move is `dumpsys activity activities` at the failure, before anything else runs. The three first-cell taps `JD-089` left
are converted too (see `GAP-205`). The tap by the field's name reaches a later cell as it reaches the first:
`.maestro/focus-cell.yaml` takes `CELL_INDEX`, and every driver above ran green on the tablet.

### GAP-210 — A press on the right half of a minimum-width tab closes it

On a 320dp window a strip of four tabs gives each the 80dp floor, and the close button's 24dp box sits at
x=52..76, so Compose's 48dp minimum touch target for it spans x=40..88: the press that lands on a tab's centre
(x=40) is the close button's. Read on `dev36` at 320x640: `TabCloseSiblingsTest`'s long press at the centre of
`a.py` removed `a.py` from the back stack and opened no menu (the tree after it had three tabs at 107dp and no
second window), at x=39 the menu opened and the stack kept all four, at x=41 `a.py` was gone. The same fact
reaches a tap, since a tap at x>=40 is the close button's too: the tab's right half activates nothing. At 360dp
four tabs share 90dp each and the centre (x=45) is clear of x=50, which is why a 360px `wm size` override with four
tabs had hidden it; five tabs there are at the 80dp floor and read the same as four at 320dp.
Not known: whether a tap at the same point closes the tab on a device as it does under injected input, and which
of the references leaves room beside its close button on a phone. The repair reads both, then either narrows the
close target or raises the tab's floor, with a test that presses the centre of a minimum-width tab.

### GAP-211 — A cold `dev36` boot raises SystemUI's "isn't responding" dialog, and the repairs so far clear it rather than prevent it

Seen on a cold boot of `dev36` (`-no-window -gpu swiftshader_indirect`) from 2026-11-03 to 2026-11-17: Maestro flows stopped
at it over the Spaces home on four days, a cold boot after a 180 s idle on 2026-11-17 had it up when the suite's driver
started (it pressed `Wait`; whether it returned mid-run was not sampled), and the instrumented suite ran its whole length under it
(`mCurrentFocus` was `Application Not Responding: com.android.systemui` in 789 of 789 samples taken every 2 s),
which is why four focus tests that need the root's focus failed alone while Compose-only assertions passed.
What was tried and what it showed: clearing the dialog returns it; an idle wait of 45, 120, 180 and 300 s after
`sys.boot_completed` gave three clean runs and three with the dialog; a host at load 1.2 with every job slot free
still raised it, so a loaded host does not explain it; one failure frame showed Play services' DroidGuard and Pay
tasks running 60 s after boot on the `google_apis` image. `am instrument` alone ran clean five times on one day.
`scripts/clear_system_anr.py` presses the dialog's `Wait` before the suite and the driver refuses to start if
one stays up; that bounds the damage and does not say why it appears.
Measured by changing one setting at a time against five cold boots each, the dialog counted per boot
([ADR-0161](adr/0161-a-cold-dev36-boots-dialog-is-cleared-not-prevented-because-no-setting-gave-none-twice.md)):
the baseline 3 of 5, 4096 MB of RAM 3 of 5, an image without Google APIs 3 of 5, Play services held off 5 of 5,
a restored snapshot 0 of 5 (not a cold boot), and `-cores 2` 0 of 5 and then 5 of 5. The `config.ini` 96M against
the guest's 2560 MB is the emulator raising the RAM itself, and is not the cause. No setting is kept and the
stopgap stays. Not known: why it appears; the core count is the one setting not ruled out, since its two samples differ in the host's load as well.

### GAP-213 — A connect from inside the Space to a docker guest's listener never returned, while the device browser got 200 OK

Measured in `docker-demo` runs on `SM-X216B`: a `webbox` guest (alpine + fastapi/uvicorn built by `docker build`)
bound `0.0.0.0:8137` and answered Chrome's `GET /` with `200 OK` — uvicorn's own access log is the transcript
line — yet a Space-side probe line `sleep 15; wget -T 10 -qO- http://127.0.0.1:8137 || python3 -c urllib...timeout=10`
produced nothing at all: no page, no error, and not even the `webrc=`/`PHASE1` echoes that follow
unconditionally, across ~90 s before `stopApp`. `sleep`, `wget` and `python3` all exist in the Space's rootfs;
the line is in `.ash_history`, so ash entered it. The asymmetry — a device app reaches the guest listener, the
Space's own processes apparently cannot — is the same shape as JD-107's inbound serving (Space server reached
by the browser) working. What is not known: whether the connect SYN leaves the Space unanswered or a different
piece of the line stalls; a controlled experiment would run `docker exec webbox` connecting to itself, then a
Space-side `python3 -c` connect with `JUPYDROID_SIGSYS_LOG` watched for a trapped syscall. Related: typed input
lands on the guest's pty while its relay is alive, so every non-interactive command in the demo now runs with
`< /dev/null` - typed mid-command, a line otherwise goes to the guest and never reaches the shell.

### GAP-214 — 822 `else` leaves stand against the adopted no-`else` rule

The AUD-015 census of the Kotlin tree: 629 `else` keywords — roughly 460 in expression position
(`val x = if (c) a else b`, Kotlin's ternary, whose repair restructures to `?:`, `takeIf` or a
statement plus early return) and roughly 169 in statement position (guard-convertible) — and 193
`else ->` entries. Of the 178 `else ->` in `src/main`, 16 sit on enum/sealed subjects (`CellAction`,
`CellOutput`, `CellKind`, `EscapeState`, `NotebookChordIntent`, `LauncherCommand`, `KernelChoice`,
`CompiledQuery`, kotlinx's `JsonElement`), where dropping the arm lets the compiler prove
exhaustiveness — jupyterlab's `switch-exhaustiveness-check` shape; the rest sit on open subjects or
subject-less `when {}`, where the repair is a restructure, not a keyword swap. The repair items
convert the leaves to guard clauses, exhaustive `when`s and early returns — the Working Agreement's
"early returns over nested ifs" made enforceable.

### GAP-215 — Control flow nests past the stated two levels in 645 functions

The census ran `NestedControlFlowDepth` at `allowedDepth: 1` and counted 2,334 functions past one
level — 1,689 at depth 2, 445 at 3, 156 at 4, 44 deeper. The Working Agreement's "max 2 levels of
indentation" puts the debt at depth ≥3: 645 sites, 266 of them in `src/main`; detekt's own
`NestedBlockDepth` is active but at depth 4 with block semantics (no lambdas counted), so the stated
rule is ungated at its stated threshold. The deep tail is lambda-driven, not `if`-nesting — 24 of the
26 depth ≥5 sites in `src/main` are Compose content blocks and `buildJsonObject` trees, the class the
repair items sequence apart from the control-flow repairs. Adopted depth — 2 (stated) or 1 (the
item's wording) — is the gate task's call; both numbers are produced.

### GAP-216 — 8,860 expressions traverse past one link

`OneDotPerExpression` counts every `.`/`?.` link past one on an outermost `KtQualifiedExpression`:
1,798 findings in `src/main` and 7,062 in `src/test`/`src/androidTest` (fixtures, scripted fakes and
assertion fluents). The `src/main` sites mix real tell-don't-ask violations — `row.heading.key`,
`uiState.value.notebookId`, `capped.matches.size` — with idioms the predicate also counts, `?.`
navigation (`model[field]?.jsonPrimitive?.content`) and collection pipelines
(`listFiles().orEmpty().asList()`); package/type heads and a `builderTypes` list are exempt. The
repair items split the Demeter repairs from the idiom conversions and sequence `src/main` first; the
rule is unstated today — the item proposes it — so the gate gets a prose home when it joins.

### GAP-217 — About 200 declared names carry abbreviation tokens

The 62-token candidate dictionary matched 366 declarations. `spec` (99) and `env` (66) are the
domain's own vocabulary — `KernelSpec`, `kernelspec`, the shipped `jupydroid-env` tool and a
kernelspec's `env` wire key — not abbreviations; the enforced dictionary is pinned from the census
when the rule joins the gate. The remaining ~201 sites carry `args` (55), `msg` (52), `params` (23),
`seq`, `op`, `img`, `tmp`, `exec` and a ≤4 tail — the repair items rename them to the spelled forms.

### GAP-218 — The commit gate's detekt runs light over `main`+`test` only

The `detekt` pre-commit hook runs the aggregate tasks (`scripts/gradlew-jbr detekt
:extension-api:detekt :extensions:git:detekt :extensions:ai:detekt :detekt-rules:detekt`), which pass
`--analysis-mode light`: `RequiresAnalysisApi` rules are dropped silently — `OneDotPerExpression` read
a false zero until the census ran the per-compilation tasks — and `src/androidTest` is outside the
aggregate task's source sets (1,196 vs 1,474 kt files on `:app`). The per-compilation tasks
(`detektDebug`, `detektDebugUnitTest`, `detektDebugAndroidTest` on Android modules; `detektMain`,
`detektTest` on JVM ones) run `full` with the compilation's classpath. Until the hook names them, an
activated rule 3 — and the androidTest half of all four — is a gate that cannot fire.

Repaired where it was measured: the `detekt` hook's entry names the thirteen per-compilation tasks
verbatim (`:app:detektDebug`, `:app:detektDebugUnitTest`, `:app:detektDebugAndroidTest` and their
siblings on `extension-api`, `extensions/git`, `extensions/ai`, plus `detekt-rules`' and
`call-graph`'s `detektMain` and `detektTest`), and `check_gradle_hook_scope.py` refuses any
`detekt` task token that is not one of them — an aggregate or `*SourceSet` name can no longer slip the gate back into light mode. The
repair widened what the gate sees before it added the four rules: the full run reports **315
default-ruleset findings the light mode had always dropped** (`LongParameterList` 106, `LongMethod`
79 — mostly in `src/androidTest`, which no task had ever analyzed — plus the other
`RequiresAnalysisApi` rules: `InjectDispatcher`, `SuspendFunWithFlowReturnType`,
`UnsafeCallOnNullableType`, `HasPlatformType` and their like). Those join the calisthenics tail in
each module's generated `detekt-baseline-<compilation>.xml`: the ratchet holds the gate green while
only violations written after adoption fail.

### GAP-219 — A start leaves the last sessions' files in `run/` on the installed release

`SpaceDirs.clearRuntime()` empties `run/` and `JupyterServerLauncher.start` calls it before a server
is built (`app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`,
`JupyterServerLauncher.kt`), and the installed 0.8.0 APK's own `classes2.dex` contains that call.
The tablet's installed release contradicts it: across five server starts `run/` held **340
`kernel-*-ipc-*` entries that never fell to a session's own set** (340/340/340/340/345), the count
grew by five on the force-stopped cycle, and only the graceful Stop's kernel cleanup removed its
own five. The kernel IPC sockets are
zero-byte, so `du` stays at 132–136 KiB while the entry count is what grows. The repair starts by
proving which start path the shipped build takes — a debuggable arm64 build or an instrumented
assertion in the launcher — then making a start leave only the new session's files; a second fix of
the same code before the cause is established would be a guess.

### GAP-220 — A keystroke costs its two frames, and the four render sites share one render

Every recomposition called `EditorScreen.kt`'s `tableOfContentsHeadings`, which walks every cell and
calls `render()` on every output (`CellHeadings.kt`'s `outputHeadingsOf`), so base64 image payloads
were decoded and discarded even for cells off screen. `CellOutputsView.kt` drew the whole list and
the drawn prefix again under the output cap; `SearchHit.kt` and `CellHeadings.kt` rendered a third
and a fourth time. `CellOutput.render()` now reads one memo per output content
(`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt`), and `CellOutputs` draws its
prefix as a slice of the one pass; the memo is confined by the mechanism its invariant needs
([ADR-0185](adr/0185-a-shared-mutable-site-is-confined-by-the-mechanism-its-invariant-needs.md)).

**What a keystroke spends, measured on `SM-X216B`** (debug build, the audit's fixture, ten against
twenty keystrokes so the focus and IME setup cancels, three cycles, medians): **42 ms** in the image
cell and **46 ms** in the text cell. The state's 400/440 ms at ten keystrokes fits `42·n - 20` and
`46·n - 20`, so nothing is paid once at the start of a burst, and **the audit's 270/310 ms is not
reproducible as the per-keystroke cost this way**. Attributed with `atrace gfx view` over exactly
ten keystrokes (`FOOTPRINT_TRACE=1`): two frames per keystroke, and over the ten - 21 frames - the
image cell spends recomposition 83 ms (21 × 4.0), draw-command recording 67 ms (21 × 3.2),
RenderThread drawing 113 ms (21 × 5.4) and key dispatch 75 ms (20 × 3.7); `dumpsys gfxinfo
framestats` puts measure/layout at 0.07 ms and the GPU at 2.3 ms a frame. The text cell has the same
shape (recomposition 65 ms, draw recording 83 ms, key dispatch 95 ms over 21 frames). The window is
one `AndroidComposeView`, so a frame re-records what is visible: a caret blink alone is 6 traversals
and 6 draws in 3 s with a field focused and nothing typed.

What is left is the frame, not a document walk: a `simpleperf` profile of the scroll on `SM-X216B`
(5,306 samples over 8 s, `FOOTPRINT_PROFILE_SCROLL=1 scripts/footprint-notebook-driver.sh`) holds
no base64 or bitmap decode at 0.5 % - the whole decode path is at most 26 samples, about 21 ms of a
4,980 ms scroll - while the draw pipeline (11.3 %), `EditorContent` (11.1 %), `EditorCell` (10.6 %)
and the HTML table's measure (5.6 %) carry it, so no image cache is warranted; what remains is the
window's own frame, and [ADR-0197](adr/0197-a-notebook-draws-its-viewport-and-renders-each-output-once.md)
records why no per-cell drawing isolation is built for it.

### GAP-221 — The notebook windows by cell, and the focused head is the one frame that outlives its viewport

The audit said "the whole document is composed, so off-screen outputs cost what on-screen ones do".
It is not: `EditorContent` draws `LazyColumn(itemsIndexed(onScreen))` keyed by cell id and typed by
cell kind (`app/src/main/java/com/jupydroid/app/ui/editor/EditorContent.kt`), so a cell past the fold
is not built - the one exception is Compose's own, below. Measured on `SM-X216B` by `EditorCellsWindowTest` (30 one-line cells,
`scripts/instrumented-suite-driver.sh`), the composition holds **6 of 30 frames** — c1 through c6 —
and scrolling to the last cell leaves c2 through c25 with no node at all.

One cell is the exception, and it is Compose's own: the head frame owns command mode's keyboard
focus, and `Modifier.focusable` pins a focused item through `PinnableContainer` so a lazy list does
not dispose the focus owner (the placed position of a pinned item is not its real one — the dump
shows the head at `t=-102`). It is one cell, it survives only until the head moves — the test moves
the head to the last cell and the first frame goes — and it is what keeps the keys aimed at
something after a touch scroll.

What the scroll still costs is the frame, not the document: **4,980 ms of CPU at 102.6 % of a core,
PSS 204,441 kB, 329 frames, 9.12 % janky, p99 85 ms** over three untraced cycles of the audit's
fixture (`scripts/footprint-notebook-driver.sh`), where the audit read `125,038 kB` and `69.5 %`.
The profile holds no decode at 0.5 % (GAP-220), so no further windowing mechanism is warranted
([ADR-0197](adr/0197-a-notebook-draws-its-viewport-and-renders-each-output-once.md)).

    ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh com.jupydroid.app.ui.editor.EditorCellsWindowTest

### GAP-222 — A closed tab returns its shell, and the residue is the platform's high-water

Ten terminal tabs open from a 105,529 kB workspace, cost about 1 MB each, and closing all ten left
**+5,507 / +5,136 / +8,953 kB against the workspace baseline across three cycles**, with local
binders up from 27–29 to 60–72 — and the Running panel still listed the shells, because the close
detached the socket without ending the pty. The same readings show the object graph was never the
residue: the Java heap returns to (or below) the workspace baseline, so the entry's
`ViewModelStore` was already cleared on pop. What stays is the platform's own: binder nodes and a
small native-heap residue. A closed terminal tab now ends its shell (`TerminalPaneViewModel.onCleared` →
`DELETE api/terminals/<name>` on the application scope), while a covered tab only detaches and the
server replays it on return, so the panel holds no terminal once its tab is gone
([ADR-0198](adr/0198-a-terminals-shell-ends-with-its-tab-and-a-covered-tab-is-not-a-close.md)).

### GAP-223 — The shipped APK is 74.5% assets and 24.4% unminified dex, and carries three non-arm64 ABIs

The installed 0.8.0 base APK is 222,349,289 bytes: assets 139 entries / 165.6 MB stored (the base
rootfs 104.1 MB and the gnu 61.2 MB), dex 54.2 MB across four files with `isMinifyEnabled = false`,
and `lib/x86`, `lib/x86_64` and `lib/armeabi-v7a` two entries each (685 KB) beside `lib/arm64-v8a`
even though the runtime is arm64-only (ADR-0003). The built debug APK is 244.5 MB and the unsigned
release 221.9 MB; the release's own assets carry `space-tools`' test files. The repair keeps every
feature — arm64 alone, an R8 dex, and one delivery per Space: its image and its glibc overlay, two
archives installed in one start
([ADR-0202](adr/0202-a-spaces-image-and-its-glibc-overlay-are-two-archives-and-one-install-pass.md)).
The release measures **148,237,890 B**, its assets **140,078,104 B** over two payloads with no test
or source material, and its dex **6,681,288 B in one file**, measured by the built artifact and an
install that runs every feature.

### GAP-224 — The rootfs and the APK ship development materials

The base rootfs extracts to 490 MB and the gnu to 281 MB, with debugpy's Windows PDBs and C sources
and nbdime's source map inside; the APK's assets carry `space-tools`' `docker_test.py`,
`jupydroid_proot_test.py` and `ruff.toml`. The installed image's two blobs also differ from the
working tree's (the installed reading is the shipped one; a rebuild ships the tree's). The repair
strips what no runtime needs at image build and at packaging, and re-measures the tarballs and the
APK's assets group; every feature stays.

### GAP-225 — The Space's scratch and workspace are unbounded and unsurfaced

A Space's tree is 3,222.0 MB over 22 top-level paths: the app's own dirs 1,677.8 MB
(`/home/jupydroid` 1,510.2, `/tmp` 163.4, `/pkgs` 3.0, `/server-logs` 1.1, `/run` 0.1) and the
extracted image 1,544.1 MB. `SpaceDirs.clearRuntime` cleared `run/` and not `tmp/`, and across five
cycles `/tmp` grew 159,859 → 159,876 KiB; the workspace grew by the notebook save. Nothing on screen
said how big a Space is (`GAP-147`), and `dumpsys diskstats` reported 2,129.6 MB app data, 1,092.3 MB
below the tree on a tablet up 21 days, so the platform's figure is not a live reading.

The scratch is emptied at each start. `SpaceDirs.clearScratch()` runs where the server is built, in
`prepareWritableDirs`, with the primitive `run/` already used — `Files.delete` per entry, so a
socket or FIFO that a `deleteRecursively` fold leaves behind cannot survive — and keeps the
directory, because the language server can outlive a server stop
([ADR-0203](adr/0203-a-spaces-scratch-is-emptied-at-every-start.md)). Three start/stop cycles on the
tablet then read 15 KiB seeded before each start and 7 KiB in two entries after it, returning to the
same two entries rather than adding a set of `proot-*` directories per cycle; what is left is the
running server's own `proot-*` directory and the SIGSYS log written after the clear. The workspace is
deliberately not cleared — it is the developer's own files — and the row's figure is what makes its
size visible ([ADR-0204](adr/0204-a-spaces-size-is-a-reading-off-its-own-tree-drawn-on-its-row.md)):
`base · Yesterday · 955.8 MB`, 1,002,268,826 B over 41,902 regular files at a launch, and again
after each Start and Stop once the walk lands.

### GAP-226 — Stop ends the server, kernel and terminal but not the language server

Every one of three measured cycles' Stop left the pylsp pair (~49.7 MB) running; a 60 s
backgrounded Space did not end it either, against the idle stopper's stated grace, and only a
force-stop ended it because its pipes closed. `Stop` is the Space's own control and had no
language-server half. The repair ties the server to its last notebook and to the Space's Stop:
`LanguageServerPort.stop(space)` ends the process, `LanguageServerClients` counts the notebooks that
hold it, `SpacesViewModel.stop`/`delete` end it, and a start is non-cancellable so a cancelled
diagnostics sync cannot leave a second pair. Three tablet cycles then read one pair after the run,
none after the notebook closed (with the server still up), and none after Stop
([ADR-0199](adr/0199-a-spaces-language-server-ends-with-its-last-notebook-and-its-stop.md)).

### GAP-227 — A notebook opens with none of its diagnostics drawn

On `SM-X216B`, opening a three-cell notebook and running only its warm-up cell draws no gutter
mark and announces no `diagnostic on line 1: …` description for either cell that was not run,
while a cell that has just been run draws its own mark in the same frame (`%pip install numpy`
carries a red one, the `Real Kernel` fixture's import line a yellow one). The server is not the
missing half: `pylsp --version` answers `pylsp v1.15.0` in the Space's terminal, `pyflakes 3.2.0`
and `pycodestyle 2.12.1` import there, and `virtual-document` completes across cells in the same
session. **Reproduced on `HEAD` as well as on a working tree four commits later**, so it predates
the editor-rendering slice, whose changes only choose a span for a mark that already exists.
`.maestro/diagnostics.yaml` is the reproduction: its first assertion is the one that fails.

The Space's script scratch is why the language-server *device tests* used to read red on the same
device without the feature being broken: they scanned the cumulative `tmp/sigsys.log` for any line
outside `{syscall=235, syscall=425}`, and a `syscall=439` (`faccessat2`) line an earlier guest wrote
there is answered `ENOSYS` by the patched proot rather than killed. Each assertion now reads from a
mark taken before its own run ([ADR-0191](adr/0191-a-refusal-assertion-reads-the-log-from-its-runs-mark.md)),
so the stale line no longer fails it; `pylsp --version` appends nothing to it (31 lines before and
after), and a start now empties the Space's `tmp/`, so the log begins each run empty
([`GAP-225`](#gap-225--the-spaces-scratch-and-workspace-are-unbounded-and-unsurfaced)).

### GAP-228 — `cell-selection` cannot pass on the tablet at either width

`.maestro/cell-selection.yaml` describes a notebook bar whose *"Back to files"* arrow both exists
while a run is being marked and comes back when the run collapses. Neither holds on `SM-X216B`, in
either orientation, and both failures reproduce on `HEAD` (built from `c0421e377`) as well as on a
working tree carrying the cell-menu slice:

| Window | Window class | The assertion that fails | What the frame shows |
|---|---|---|---|
| 1920×1200, 1280dp, two panes | expanded | `assertVisible: "Back to files"`, after *Extend to top* collapses the run | the notebook bar is back, with `Code ▾`, the kernel and the overflow — and no arrow anywhere, because the arrow lives on the tab strip and the tab strip is only drawn below two panes |
| 1200×1920, 800dp, one pane | medium | `assertNotVisible: "Back to files"`, while `1 cell selected` is up | the tab strip keeps its leading ← `Back` and its tab above the selection bar, so the arrow stays while the run is marked |

The rule the arrow follows is `MainAreaTabStrip`'s own and is asserted by
`.maestro/back-at-one-pane.yaml`: below 840dp the document is the window, so the tab strip carries
the way back. The selection flow's two assertions predate that placement and describe a bar
shape no width has today. A driver reproduces it in either orientation — `scripts/cell-selection-driver.sh`
after `settings put system user_rotation 1` (landscape) or `0` (portrait) — and its
`step-0NN-assertCondition-Back_to_files.png` is the frame above. The flow is otherwise green up to
its failing assertion in both runs, so nothing in the selection model is implicated.

### GAP-229 — The kernel indicator's *Starting* state is shorter than a screen poll

`KernelStatus.STARTING` is derived from "a run has work and no session is open yet"
(`app/src/main/java/com/jupydroid/app/ui/editor/KernelStatus.kt`), and on an installed Space that
window is 18–54 ms, because the Space pre-warms a spare kernel and the first run binds it instead
of spawning one. Logcat from the flow's own run, before it was split into the two parts below:
`kernel.session.requested` at 00:29:34.864 and `kernel.spare.bound`/`kernel.session.opened` at
:34.882 (18 ms); after a *Shut Down Kernel* and a second run, requested :56.602 → opened :56.656
(54 ms), with `kernel.socket.connected` 2.0 s later. No Maestro poll is that quick, so the flow's
second assertion cannot pass on a device whose Space is already installed — it was written for the
cold case, where the install, the server and the kernel all happen inside the window (its own
comment calls it "the fourteen seconds"). The arms are pinned on the JVM by `KernelStatusTest`, and
*No Kernel*, *Busy*, *Idle* and the picker's open are on screen in the same run. Two repairs are
`JD-NNN`-sized: derive the state from the socket's connection rather than from the session object
(the connect is 2 s, so *Busy* is currently claimed while nothing can execute), or run the
assertion in a state where a kernel really is being spawned.

**Repaired where it was measured, by the second of those two.** The flow is now two parts: part
one opens the notebook, asserts *No Kernel* and backgrounds the app;
`scripts/kernel-indicator-states-driver.sh` waits out
the idle backstop, which stops base's server with the document still open; part two resumes with
`stopApp: false`, and its Run pays the whole bring-up - server boot, session POST, kernel spawn -
inside the connect. Measured on `SM-X216B`: the finished cell reports `ran in 18.1 s` against its
own six-second sleep, so *Starting* held for roughly twelve seconds and an 18 ms window became a
pollable one. Two consecutive driver runs are green. The derived-state repair above - *Busy*
claimed while the socket is still opening - is untouched and stays open.

### GAP-230 — The debugger flows arm a breakpoint left of the number column

Every debugger flow arms a breakpoint with `point: "39%,30%"` — a point tap because the gutter
draws on a canvas and carries no semantics node — and on `SM-X216B`'s 1920×1200 two-pane layout
39% is 749 px, inside the explorer's file list: the number column sits at 45% and the code field
starts at 46%. The tap arms nothing, the cell runs through to `42`, and the flow's own `[*]:`
assertion refuses it. Measured on `debugger-frame-reselection`'s `step-018-assertCondition-[_]`
frame (a finished cell, an empty gutter) and on the variables-panel driver's first run of
`.maestro/debugger-stops-at-breakpoint.yaml`. With `45%` for the column and `30%` kept for the
second line's row, the dot turns red and the kernel pauses at line 2;
`.maestro/debugger-stops-at-breakpoint.yaml` carries that fix and the variables-panel driver is
green through it (the panel shows `<module> — line 2` and `x: int = 41`), while
`debugger-arms-and-runs`, `debugger-evaluate`, `debugger-frame-reselection`,
`debugger-reattach-after-clear` and `conditional-breakpoint` still carry `39%`.

### GAP-231 — `kernel-history-setting` asserts a notebook-menu row the app does not have

`accessKernelHistory` is a `SettingsToggleRow` on the Settings screen
(`app/src/main/java/com/jupydroid/app/ui/settings/SettingsScreen.kt:144`), and no "Enable kernel
history access" or "Disable kernel history access" string exists anywhere under `app/src/main` —
`grep -rn "Enable kernel history access" app/src` answers nothing. `.maestro/kernel-history-setting.yaml`
taps "Notebook actions" and then asserts that row, so it fails at its first assertion:
`Assertion is false: "Enable kernel history access" is visible`, on the open notebook with the
overflow menu drawn (measured while closing the editor's no-`else` slices). The repair is not a
selector change: the flow's whole shape — the label flipping between Enable and Disable, and the
same row read back after the app dies — rests on a menu row that never existed, so it needs
rewriting against the Settings toggle and whatever state a flow can read there. The sibling
`.maestro/access-kernel-history.yaml` had the same step and was repaired to turn the setting on
from Settings, which is what made it green.

### GAP-232 — The signature card is composed but not displayed on `SM-X216B`

`SignatureHelpPopupTest` fails 7 of its 9 cases on `SM-X216B` with *"Signature help … is not
displayed"*; the two that pass are the ones asserting the card's absence, so every case that
expects the card is red. `CompletionPopupAnchorTest` and `SymbolInfoPopupTest` are 8 of 8 green on
the same device and the same build (`5f8de42fe`), and the field's popups are drawn through the same
`Popup` anchor, so neither the popup pipeline nor the anchor is the missing half. The real app
agrees: with the `base` Space's kernel up, a cell holding `os.path.join()` with the caret inside
the parentheses draws no card in the frame. `dev36` has no reading — another repository's job held
the host queue for the whole window (load 12–14, the emulator job `waiting`), so the emulator never
booted. The last green run before the editor's Compose content blocks were flattened (`5f8de42fe`)
was 198/199 with only `theCardsEdgeRestsOnItsCaret` red, so the six cases that fail now were green
then. The repair builds the parent tree on an idle host, runs the class on both devices, and fixes
the behavior red-first ([`JD-125` in the backlog](backlog.md)).

### GAP-233 — A Stop and a Run in one sitting can kill the app on an already-bound spawn socket

The first run of `.maestro/cold-start-first-request.yaml` on `SM-X216B` (the installed debug build,
1.0) died at the flow's `Stop Base (base)` then `Run Base (base)` step: the process went away, the
window was reported `EXITING` with a `DeadObjectException`, and the frame Maestro captured was the
launcher. Logcat holds the cause:

```
E/AndroidRuntime: Process: com.jupydroid.app, PID: 29876
E/AndroidRuntime: java.io.IOException: Address already in use
    at android.net.LocalServerSocket.<init>(LocalServerSocket.java:49)
    at com.jupydroid.app.data.space.SocketProotLauncherService.listenIn$default(SocketProotLauncherService.kt:74)
    at com.jupydroid.app.data.space.SocketProotLauncherServiceKt.syncSpawnServices(SocketProotLauncherService.kt:42)
    at com.jupydroid.app.data.space.SocketProotLauncherServiceKt$watchSiblingProotSpawns$1$1.emit(SocketProotLauncherService.kt:25)
```

Two things make a bind failure fatal rather than a refused start: `LocalServerSocket(socketName)` is
constructed as `listenIn`'s default argument, and its throw reaches the `running` collector on
`Dispatchers.IO` with nothing to catch it, so the whole process exits. The abstract name
`jupydroid-proot-<spaceId>` belongs to the process, so it is still bound when the previous service
for that Space was not closed - and `AutoCloseable`'s `runCatching { server.close() }` swallows a
close that fails, leaving the name held with no record of it. Two later runs of the same flow, and
the flow's deletion half alone, bound the name fresh and passed, so the state needs an earlier
Start-then-Stop-then-Start inside one process to reappear. The repair first reproduces that sequence
(a Stop and a Run in one process), then makes a bind that finds the name held a refusal it reports
and retries rather than an exception that ends the app.

### GAP-234 — A Space's stop leaves its spare, its running report and its exit watch to the next start

`SpaceServer.stop()` is `startLock.withLock { launcher.stop() }`
(`app/src/main/java/com/jupydroid/app/data/space/SpaceServer.kt:121-122`), and three things a start
began outlive it. The `spare` deferred (`:71`) is cancelled only by the *next* start's
`prestartSpare` (`:135-145`), so a stopped server's spare kernel is still awaitable and
`claimSpareKernel` (`:116-119`) hands it out with no check that the server it was started on still
runs. `reportRunning(false)` is not `stop`'s to publish either: it comes from `watchForExit()`
(`:124-133`), which takes no generation, and `JupyterServerLauncher.awaitExit` reads `process.get()`
at call time (`app/src/main/java/com/jupydroid/app/data/space/JupyterServerLauncher.kt:172-175`), so
a watcher left from start N returns on the `process.set(null)` a stop performs (`:158-159`) and then
finds start N+1 alive at its `isRunning()` check (`:162-165`) - the `false` that says the Space
stopped is dropped. The rebind half is `GAP-233`'s: `SocketProotLauncherService.listenIn` binds in
its default argument (`SocketProotLauncherService.kt:74-80`) inside the running collector's
`syncSpawnServices` (`:30-44`), so an `IOException` from a still-held abstract name reaches a
`launch` on `Dispatchers.IO` with nothing to catch it and the process exits. Reproduced by the
sequence `GAP-233` records, and by reading the three fields a `Stop` leaves untouched. The repair is
a `watchForExit(generation)` whose report is dropped when the generation moved, a `stop()` that
cancels the spare, awaits the exit and reports Stopped under the start's lock, and a `listenIn`
whose close joins its accept loop while a held name is a bounded retry it can refuse.

### GAP-235 — A symlink out of the workspace cannot be addressed, and a broken one does not hold its name

`WorkspaceRoot.fileAt` checks containment with `rootDir.canonicalFile` and
`File(root, path).canonicalFile` (`app/src/main/java/com/jupydroid/app/data/disk/WorkspaceRoot.kt:38-44`),
and `getCanonicalFile` resolves the **final** component, so `root/out -> ../outside` fails the
`require` even for an operation that only addresses the link - a delete or a rename from the
Explorer - although the class's own contract returns "the file the path *names*, not the file it
resolves to", because a move or a delete built on the canonical path would touch the target
(`:26-36`). `freeNameIn` then asks the opposite question from `isPresent` beside it:
`incrementedFileName(wanted, insert) { File(parent, it).exists() }` (`:74-82`) follows links, so a
name a dangling symlink holds reads free and a create lands on it, while `isPresent` exists for
exactly that case and says a broken link is something and the name it holds is taken (`:45-53`).
Reproduced in a JVM test: a link to a directory outside the root makes `fileAt` throw, and a
dangling link inside it leaves `freeNameIn` answering its own name. The repair checks containment on
the parent chain without resolving the final component, and routes `freeNameIn` through `isPresent`.

### GAP-236 — A symlink entry's target is unchecked, so a later entry can be written through it

`TarEntryWriter` resolves an entry's own name lexically (`resolveInside`,
`app/src/main/java/com/jupydroid/app/data/space/TarEntryWriter.kt:146-152`), validates a **hard**
link's target through that same guard (`:94`), and creates a **symlink** with whatever target the
archive states (`:93`, `linkTo` at `:165-170`). An archive can therefore carry
`link -> ../../outside` followed by `link/file`, whose lexical resolve passes, and `openReplacing`
(`:154-163`) then deletes and writes outside the Space. The lexical resolve is deliberate and
documented - `canonicalFile` would reject the loader link the image is built with (`:139-145`) - so
the repair is not "canonicalise": it is to refuse a symlink whose target leaves `root`, and to check
that every intermediate directory an entry passes through is not such a link. A two-entry archive in
a JVM test over a temporary root reproduces the write outside it.

### GAP-237 — The history walk writes the cell from the kernel's IO pool

`NotebookHistory.commit` calls `into(entry)` inside `synchronized(state)`
(`app/src/main/java/com/jupydroid/app/ui/editor/NotebookHistory.kt:190-200`), and the walk runs on
`applicationScope` - a `Dispatchers.IO` pool (`app/src/main/java/com/jupydroid/app/JupydroidApplication.kt:156`)
- which `NotebookKernel` keeps as its `kernelScope` (`.../ui/editor/NotebookKernel.kt:117`). `into`
is `FocusedCellInput.replaceAll`, which reads the attached `TextFieldState` - a `mutableStateOf`
its fields attach and detach on the screen's thread (`.../ui/editor/FocusedCellInput.kt:47-60`) -
and edits it (`:117-123`). JD-120 deliberately put the write inside the monitor
(`.../ui/editor/NotebookHistory.kt:184-200`) so a `reset()` landing between the generation check and
the write cannot move an old walk's entry into the cell focus moved to, so the repair is not "move
the write out of the lock": it is to make the write main-confined and snapshot-safe while the
generation check and the write stay one step under the monitor. No deadlock is claimed - `reset()`
takes `state` and writes only an `AtomicReference` (`:124-137`) - and no flow has failed on it: it is
a reading of the code, not an incident, which is why it is an item rather than a hot fix.

### GAP-238 — An idle stop can land on a cell that started as the grace expired

`IdleServerStopper.onAppStopped` waits out the grace and calls `stopServer()`
(`app/src/main/java/com/jupydroid/app/data/space/IdleServerStopper.kt:48-55`) with no second look at
`cellsInFlight` or `terminalsOpen`: `isQuietForGrace` times out (`:66-67`), `awaitIdle` returns, and
the coroutine is between that timeout and the `stopServer()` suspension when another thread can begin
a cell - which the backstop then stops the server under. Reproduced by a fake activity flow that
turns busy as the timeout fires; the repair re-reads the combined count and stops only if it is still
zero, in one step. The lazy `container` the lifecycle callback names
(`.../JupydroidApplication.kt:125-127`) is **not** a second defect: the first activity's frame reads
it (`app/src/main/java/com/jupydroid/app/MainActivity.kt:40`), so it is built before any `onStop`
can arrive.

### GAP-239 — A notebook whose metadata holds an object where a string belongs opens in the error state

`Notebook.metadataString` ends `?.jsonPrimitive?.content`
(`app/src/main/java/com/jupydroid/app/domain/model/Notebook.kt:128-129`). `jsonPrimitive` throws
`IllegalArgumentException` for a `JsonObject` or `JsonArray`, and `JsonNull`'s `content` is the
string `"null"`, so a notebook carrying `"language_info": {"name": {}}` fails
`kernelLanguage` → `kernelPreference`, and the editor's read catches that exception and shows its
message as the notebook's error (`.../ui/editor/EditorViewModel.kt:314-321`) - the file does not
open. A notebook carrying `"language_info": null` opens and asks for a kernel whose language is the
literal `"null"`. No shipped writer emits either; a hand-edited file or another tool's does, and
`preserved` exists to carry "anything a newer tool wrote" (`Notebook.kt:88-90`). The repair reads the
field as `(… as? JsonPrimitive)?.contentOrNull`. `DeletedDocumentSessions.stopIfNeeded`'s
`singleOrNull` (`.../domain/model/DeletedDocumentSessions.kt:52-55`) is *not* a defect beside it: it
transcribes `SessionManager.stopIfNeeded` (`jupyterlab@7f0e6906 packages/services/src/session/manager.ts`),
which stops a session only when exactly one holds the path, and this app's console shares its
notebook's session rather than minting a second one (`NotebookKernel.attachConsole`,
`.../ui/editor/NotebookKernel.kt:258`).

### GAP-240 — A Space's server takes seconds to answer, and one extension's import is most of it

Eight flows run back to back against the installed release on `SM-X216B` read the pair
`starting jupyter_server for Space base` → `jupyter_server listening on` in
`adb logcat -s JupydroidSpace` at **8.395, 8.477, 8.801, 8.806, 8.886, 8.886, 8.940 and 9.029
seconds**, where ADR-0081 measured the same pair at 2.37-3.56 s before the extension set grew. The
server's own log names where the time goes: `jupyter_ai_persona_manager` imports in **0.9294 s**, and
`jupyter_server_mcp`'s `start_extension` spends **4.792 s** between its own "extension was
successfully started" and "Starting MCP server", printing FastMCP's banner and an `Update available:
4.2.6` check on the way;
the first request after it is answered in **2026.88 ms**. ADR-0193 made a start wait for a serving
server, and Jupyter Server awaits the extension start hooks before it serves (`_post_start` →
`extension_manager.start_all_extensions`), so that import is on the boot. The release also runs
`--ServerApp.log_level=DEBUG` (`app/src/main/java/com/jupydroid/app/data/space/JupyterServerLauncher.kt:377`)
with no `INFO` path a shipped build needs. Reproduced by the two logcat lines of any start, and by
the Space's `run/` `jupyter_server.log` that carries the import, the banner and the request timing.

**Repaired.** The boot paid three costs before its socket answered, and each is gone.
`jupyter_server` binds the socket, writes its runtime file and starts its loop, then awaits every
extension's `start_extension` on that same loop - so the MCP extension's import of `MCPServer`
(fastmcp, uvicorn, starlette), its construction, middleware and tools held the first answer for the
3.473 s of the shipped log. The hook's whole preparation now runs on first demand off the loop
([ADR-0242](adr/0242-the-mcp-server-loads-on-first-demand-not-at-server-start.md), superseding
[ADR-0223](adr/0223-a-server-extensions-load-leaves-the-loop-that-answers.md); `8a326a538` was the
first off-loop cut). The `Update available: 4.2.6` PyPI request is no longer made on the boot
(`a1ba6c55a`), a shipped server logs at `INFO` rather than `DEBUG` (`12f64e4ea`), and the image's
bytecode caches are validated by the mtime the extract restores instead of recompiled (`08e57c819`,
[ADR-0226](adr/0226-a-shipped-bytecode-cache-validates-by-mtime.md)). Measured on `SM-X216B` with
`scripts/warm-start-driver.sh`, five warm Stop-then-Run starts a side: the 8.846 s this entry was
opened on was re-read as **6.911 s** on the proot that ships now, and the shipped build answers in
**2.98 s**, 33.7 % of the opened baseline
([ADR-0227](adr/0227-a-boots-target-is-the-ratio-it-was-opened-against.md)). The last import on that
path, `jupyter_ai_persona_manager`'s **0.69 s**, is repaired too: its package keeps only its version
and extension-points function before the bind and loads the rest behind the answered socket on a
worker thread
([ADR-0232](adr/0232-a-spaces-persona-manager-loads-behind-the-socket-that-answers.md)), gated at
image build time by `tools/rootfs/server_serves_during_persona_load_probe.py`. Five warm starts a
side read **3104 ms** before that and **2603 ms** after (16.1 %), the package's own import 0.5484 s
against 0.0044 s, and the first `200 GET /api/status` on an earlier line than its registration. The
chat stack it used to pay for now shows as `jupyter_ai_router took 0.2101s to import`, and it is the
next cost of this boot.

### GAP-241 — A cold launch costs more than the frame it draws, and the notebook's run frame janks almost always

`scripts/footprint-cold-path-driver.sh` read five cold launches on `SM-X216B` at 544, 388, 410, 281
and 273 ms - a **median of 388 ms**, the first run the slowest of the five - and
`scripts/footprint-notebook-driver.sh` read **10.28 %** janky frames scrolling, **54.55 %** editing
an image cell, **54.55 %** editing a text cell and **90.91 %** on the run frame (11 frames, p50
85 ms). No profile has attributed those frames to a cause yet, and what the code says meanwhile is
where the repairs belong: `buildContainer` runs on the first activity's thread and calls
`migrateNotebooksOnce` (`app/src/main/java/com/jupydroid/app/JupydroidApplication.kt:167`), which on
a launch that needs it copies and deletes a legacy notebook directory before the repository reads
(a stamp short-circuits every launch after); the five `Disk*SettingsRepository` classes are **342**
lines of one load-save-suppress shape behind five ports with **121** lines of fakes beside them and
one `@file:Suppress("SwallowedException")` each, each reading its file synchronously wherever its
first read lands; and `getPackageInfo` is called twice in one function (`:148`, `:281`) with
`getExternalFilesDir(null)` twice beside it (`:288-289`). The Spaces home also starts a whole-tree
size walk per listed Space when it first draws
(`.../ui/spaces/SpacesViewModel.kt:211`, `weighUnread` at `:226-231`), a background read of every
file in a Space (JD-118 read 41,902 of them in base). No startup profile ships: no
`baseline-prof.txt` is tracked and `androidx.profileinstaller` is not a dependency. The repair is
one
store behind the five facades, the container's disk work off the frame path, and a startup profile.

**Repaired.** The five settings reads became one `DiskSettingsStore` read on first collection
([ADR-0236](adr/0236-a-settings-file-is-read-on-first-collection-not-when-its-store-is-built.md)); the
container's own disk work left the frame thread
([ADR-0234](adr/0234-a-launchs-disk-work-leaves-the-frame-path.md)); and the release ships a profile
captured from these journeys - `assets/dexopt/baseline.prof` grown from the libraries' 9,208 B to
**12,975 B**, **6,334** of its rules the app's own and `MainActivity` among them, compiled to
`status=speed-profile` in ART's store on the tablet
([ADR-0235](adr/0235-a-release-ships-the-profile-of-the-journeys-it-is-judged-on.md)). Measured on
`SM-X216B`, the release built from `014158431` against this one, with
`scripts/footprint-cold-path-driver.sh` (five launches a side) and
`scripts/footprint-notebook-driver.sh` (three cycles a side): the cold-launch median
**290 → 286 ms** (601, 354, 290, 287, 274 against 408, 368, 286, 243, 254 - the first launch of each
set the slowest both times), the run frame **23.33 % → 15.62 %** janky (29 → 34 frames, p50 19 →
13 ms, p90 48 → 31, p99 77 → 65, 740 → 590 ms of CPU), scroll **2.36 % → 0.94 %** and open
**3.44 % → 2.86 %**, while the image-cell edit **19.05 % → 23.81 %** and the text-cell edit
**28.57 % → 31.82 %** are the readings the item did not move: each edit's window is 21-22 frames, so
one frame is 4.5 points. A debuggable build's three cold launches logged **12** disk-read violations
each, and every one of the 36 is `Context.getFilesDir`'s `ensurePrivateDirExists` stat below the
app, none an app-requested read. A kill and relaunch kept the theme, the Recents section, the
terminal's font size and the autoclosing-brackets setting, all four read back off
`files/*-settings.json`.

### GAP-242 — A first install unpacks two archives one writer at a time

ADR-0079 measured `TarZstdExtractor` at 11.5-14.1 s over six runs (median ≈12.4 s) with one ordered
writer, and at 9.8 s with four writers reordering, declining the fan-out for ADR-0012's ordering
guarantee. A Space's first install then unpacks a second archive over the first: the image is
96,651,867 B and 431,139,706 B extracted over 24,647 files, the glibc overlay 43,056,384 B and
172,722,595 B over 13,949 files, read off `scripts/read_rootfs_payload.py` and a member walk.

**Repaired.** The fan-out ADR-0079 declined is taken with its condition met
([ADR-0237](adr/0237-a-rootfs-is-unpacked-by-four-writers-over-disjoint-paths.md)): a destination
path's hash picks one of four writers, a hard link waits for the join, a symlink is applied before
any entry written through it, and every writer asks the same `ArchiveContainment` (ADR-0207).
Measured on `SM-X216B` by `ExtractProbeDeviceTest.whatEachWriterCountCosts` (three rotated rounds,
medians): the image **31,983 → 17,882 ms** and the overlay **19,853 → 9,188 ms** at one writer
against four, six writers buying nothing (17,605 and 9,563 ms); on the app path a New Space's create
answered in **12.5 s** and a Space's first Run logged **11.5 s** from `installing Space …` to
`starting jupyter_server for Space …`, with a cell importing `numpy` and `duckdb` afterwards. What
is left is `/data`'s write bandwidth for 602 MB, not the writer count.

### GAP-243 — The tree carries weight no feature uses, and the scripts are larger than the app

Three censuses, each a command rather than a taste. The vendored
`.claude/skills/find-pass-through-functions/scripts/find_pass_through.py` over `app/src/main`
reports **67** exact forwarding functions, **36** of them in `data/space/`; each is a smell to judge
by its module's depth, not a defect by itself. `app/detekt-baseline-debug.xml` holds
**88** `LongParameterList` entries. **4** Kotlin files under `app/src/main` exceed 500 *physical*
lines - 513 (`WorkspaceDestinations.kt`), 512 (`FindTopBar.kt`), 511 (`ExplorerScreen.kt`), 503
(`EditorScreen.kt`) - which the 500-line gate does not see because it counts non-blank lines (496,
476, 488 and 500). And the tree carries more lines outside the app than in it: `git ls-files -z
scripts .maestro | xargs -0 wc -l` reads **122,549** lines across **1,948** tracked files, against
80,887 lines in 770 Kotlin files under the modules' `src/main`. The repair drains the baselines by
restructuring rather than suppression, splits the four files, and consolidates the script and flow
trees behind shared helpers once a replacement proves the same coverage.

**Repaired.** The size rules now measure what they state. `find app/src -name '*.kt' -exec wc -l {}
+ | awk '$1>500 && $2!="total"'` prints nothing, `scripts/check_file_line_length.py` counts
physical lines and fails a 501st, and all three detekt baselines hold **0** `LongParameterList`
entries (88 + 9 before). The pass-through census falls from 75 rows to **61**, every one
classified: 19 per-call routers, 10 port-required adapters Kotlin's `by` cannot express, 22 named
policy/unit/deep facades and 10 trailing-lambda false positives. The script and flow tree is
**133,258 lines / 2,010 tracked files** against the 137,475 / 2,115 baseline (3.1% below it; down
from 140,412 / 2,126 when the item was reopened): the duplicate whole-run demo drivers and flows
were retired behind the focused drivers that already prove their screens, orphan fixtures went
with them, and the repeated launch-and-open-base sequences moved into `.maestro/launched-base.yaml`
and `.maestro/launched-base-direct.yaml`. The shell-function duplication census falls from 89
names / 1,388 lines to 73 names / 1,228 lines. The 90-flow scoped suite recorded **42 green and 48 red**
before these retirements (all 48 red also on `origin/main`; the 48 are filed as `OPS-034`, each
with its first failing assertion), and the 256 other suite drivers were not re-run because the
full suite needs days of device time on this host.

### GAP-244 — A Chat permission prompt draws "Always allow" one letter per line

Reported from the published build on SM-X216B, from screenshots dated 2026-11-29. A tool call's
permission prompt in Chat shows the command it asks to run (an OpenCode `ps aux … | head`, then a
`python3 -c "import sklearn, matplotlib; …"`), and its "Always allow" button is drawn as a column
one character wide down the bubble's right edge: `A l w a y s  a l l o w`. The long command text
leaves the button no width. This happens in the side panel, where the column overlaps the command
text, and in the `untitled1.chat` tab. Neither capture shows any other choice beside it (no allow
once, no reject). In that tab, three prompts typed after it ("is it working?",
"hi?", "hi") show no reply, so a turn held by a prompt the user cannot read or press looks hung. The
repair starts with a Compose test that lays the prompt out with a long command at the panel's width
and asserts the button keeps its label on one line.

**Repaired where it was measured, and the column was not a button.** Re-read at the pixel, the panel
capture's column starts with a hyphen on its own line: it is the option the call was *answered* with,
`- Always allow` through `ChosenName`, drawn at the command's own 34 px line pitch and interleaved
with the command's lines. `ToolCallRow` is a `Column` whose first child is a `Row(mark, title,
chosenName)`, and a `Row` measures its children in order against what those before it left, so a
command that wrapped to the row's width left the name about one character wide and it broke at every
character - the space of "Always allow" taking a line of its own, which is the gap the report read as
a word break. The choices were never in that `Row`: they are a `FlowRow` of their own beneath it, and
they measured healthy on the tablet - `Allow once`, `Always allow` and `Reject` on one line each, 77,
91 and 44 dp wide at a 427 dp panel, on two rows. What the capture shows as "no other choice" is a
row already answered, which draws no choices at all.

The repair moves the name out of the command's `Row` onto a line beneath it, where its width is the
pane's and not what the command left. Measured: `- Always allow` drew on **14 lines** at a 360 dp
panel under the long command and draws on **1**
(`ChatToolCallsTest.aChosenOptionIsNamedOnOneLineUnderALongCommand`); on the tablet it reads on one
line beneath the command, in the side panel and in a `.chat` tab. The choices' own rows were already
right and a test now says so at both widths
(`ChatToolCallsTest.aWaitingCallsOptionsStayOnOneLineAtThePanelsWidth`, `…InATab`).

**The hung turn was a second defect, and it is fixed.** The three later prompts are messages, not
queue pills: `QuestionQueue.due` held a question only while `agentWriting`, and an agent writes
nothing while a permission waits, so each question was asked into the waiting turn - and
`prompt_and_reply` cancels the pending work before it takes the next prompt
(`usr/lib/python3.12/site-packages/jupyter_ai_acp_client/default_acp_client.py` in the shipped
rootfs), which drops the very request on screen. `ChatTranscript.awaitingChoice` now says a call
waits on the user and `QuestionQueue.due` holds while it does, so the question waits with its
`N queued` pill and is asked once the choice lands.

### GAP-245 — OpenCode's TUI draws broken cells in a Space's terminal

Reported from the published build on SM-X216B, opencode 1.19.3, from screenshots dated 2026-11-29.
The OpenCode tab runs `opencode` in a Space's terminal and draws it wrong in several places:
- On the start screen, the logo's half-block glyphs break into separate grey fragments.
- A dashed row of cells runs under the prompt box.
- Mid-session, the footer's `ctrl+p commands` is clipped to `rl+p commands`.
- The spinner row leaves stray cells (`…▪…`) to the left of the prompt.

Other TUIs in the same terminal were not compared. The repair starts by capturing the byte stream
(`script` or the emulator's own trace) on the screens that break, and replaying it against the
emulator in a JVM test. That shows whether the cause is a missing escape sequence, a cell-width
disagreement on the block and box-drawing glyphs, or a resize race.

**Repaired.** The cause was the drawing rule, not the program. The terminal draws every run at the
grid's cell pitch - 14.81 px on `SM-X216B` - while the font family that supplies `U+2588` and its
neighbours holds none of them, so Android falls back to a face whose advance is 0.708 em, 17.35 px.
Each such glyph therefore landed 2.5 px further right than the one before it, and a 38-column logo
ended six cells from where the grid put it: the letters overlapped and the box's border drew one
17.35 px dash per cell, running on past the box. `TerminalCanvas.drawRow` now ends a run where a
code point's advance disagrees with its columns, and `drawIntoColumns` scales it into the columns it
occupies ([ADR-0219](adr/0219-a-runs-glyphs-are-scaled-into-the-cells-they-were-measured-for.md));
ordinary text measures its own columns and takes the unscaled path, so a screen with no such glyph
is drawn exactly as before. The footer's clipped `rl+p` was opencode's own diff, not cells this app
lost: it writes the footer as four runs at explicit columns, the emulator holds all thirteen glyphs
of `ctrl+p commands` (`OpencodeSplashReplayTest`), and the drift that could make a program's model
disagree with the cells is what the scale removes. Measured on the tablet by
`scripts/opencode-splash-cells-driver.sh` over `scripts/read_terminal_block_seams.py`: on the fixed
splash adjacent block cells step 15 px - the pitch the terminal drew with a calibration line in the
same run - with 0 runs wider than their cells, where the pre-fix capture of the same splash reads
17 px against that pitch with 15 crossing runs. What remains is recorded rather than claimed fixed
(ADR-0219): a ~1 px antialiased seam between adjacent blocks, from ink ~8 % narrower than the
fallback's advance, and a **2 px** seam between stacked block rows, which is the row height shared
with the editor's code lines. `JD-160` owns both, and decided against moving the row height: a block
element's ink is drawn into its own cell instead, so `█` is the cell exactly and two stacked rows
meet, while every grid keeps the row count it had
([ADR-0228](adr/0228-a-glyph-that-must-join-its-neighbour-is-drawn-into-its-cell.md)). The box
drawing followed through the same entry point, its strokes laid out on the pixel grid so two cells'
lines name one edge ([ADR-0229](adr/0229-a-box-drawing-stroke-is-laid-out-on-whole-pixels.md)): on
the tablet the splash's prompt-box left edge reads as one line from its first `┃` row to the border
band, where the parent build broke it into a segment per row - `stroke_seam_px` 4 before and 0 after
on every frame of each run, the pty given `columns=74 rows=25` on both sides, and the four rounded
corners drawn as quarters of a circle.

### GAP-246 — `ipython` in a project's venv dies of SIGSYS in the terminal

Reported from the published build on SM-X216B, from screenshots dated 2026-11-29. In a Space's
terminal, `source .venv/bin/activate` in `~/test-123`, then `ipython`, prints two lines and ends.
First: `IPython dir '/home/jupydroid/.ipython' is not a writable location, using a temp
directory`. Then: `[1] 9443 invalid system call ipython`. The kernel survives seccomp's SIGSYS by
handling it in-process. This interpreter, started from a terminal, evidently does not, and the
home directory's `.ipython` is not writable from it. The same capture shows the activated prompt
as `((.venv) )`, with the venv's name wrapped twice. The repair starts by naming the refused
syscall (`strace -f` under proot, or the SIGSYS `si_syscall`), and by reading why `~/.ipython`
cannot be written.

**Repaired.** Measured on `SM-X216B` with `scripts/ipython-in-activated-venv-driver.sh`: in
`~/test-123`, `source .venv/bin/activate` then `ipython -c 'print(6*7)'` prints `42` and exits 0,
the prompt reads `(.venv) (test-123)`, and `os.access` reports `~/.ipython` as a writable directory.
The refused call was named by a `SA_SIGINFO` handler reading `si_syscall` out of the kernel's
`siginfo_t`: **`faccessat2`, arm64 439**, `si_code` 1 (`SYS_SECCOMP`), `si_arch` `AUDIT_ARCH_AARCH64`.
Two causes met. CPython 3.12's own `activate` put the environment's raw `bin` ahead of the wrapper
mirror ADR-0195 installs, so `ipython` ran as a glibc process with the terminal's musl environment,
without `PROOT_SIGSYS_ENOSYS`. And `tools/proot/patches/`'s arm64 table has no `[439]` row, so even
the `os.access` that survives answers for a path the kernel never sees. The activation now enters
the mirror and names the environment once
([ADR-0215](adr/0215-an-activated-gnu-environment-is-entered-through-its-wrapper-mirror.md)), which
answers the trap with `-ENOSYS` - after which glibc falls back to `faccessat`, a call proot does
translate - and repairs the doubled prompt.

### GAP-247 — `pip install streamlit` in the terminal resolves nothing installable

Reported from the published build on SM-X216B, from screenshots dated 2026-11-29. In a Space's
terminal, with no venv active, `pip install streamlit` backtracks through streamlit's releases down
to 0.8.2. It then ends with `ERROR: ResolutionImpossible`, saying no matching distributions are
available for `aiohttp`, `enum-compat`, `futures`, `pandas`, `pillow`, `tensorflow`, `tornado` and
`watchdog`. The terminal's interpreter is `/usr/bin/python3`, which is musl, on Alpine 3.23, while
the kernel's is `/opt/gnu/python/bin/python3`, which is glibc 2.41 (the same session's OpenCode
probe). A musl wheel's absence would explain some of these packages, but not `tornado` or `futures`.
So the repair starts by reading the terminal pip's configuration (`pip config debug`, any
`--only-binary`), and by running `scripts/read_wheel_platforms.py` over the named packages. Then it
decides what the terminal's install should do for a package that has only a glibc wheel. This is
related to `GAP-195` and to the pip hint `JD-141` ships, but neither covers an install that cannot
resolve.

**Repaired.** Measured on `SM-X216B` with `scripts/pip-install-glibc-only-driver.sh`, on a cold
install. The reading first: `pip config debug` in the terminal names `PIP_ONLY_BINARY=':all:'` and
`PIP_BREAK_SYSTEM_PACKAGES='1'` from the app's own environment plus `install.user: true` from
`usr/pip.conf`, and `sys.executable` is `/usr/bin/python3` on platform `linux-aarch64` - the musl
interpreter, refused every source distribution. `scripts/read_wheel_platforms.py` then shows the
cause is one dependency, not the resolver: of streamlit 1.68.0's 18 base dependencies `watchdog`
publishes no musllinux wheel at any release (0 of 57; 7.1.1 ships `manylinux*` wheels only), while
every one of the 18 has a `manylinux` aarch64 wheel. No streamlit release can therefore resolve for
the terminal, and the releases pip falls back to (0.8.2-0.16.2) want `futures`, `enum-compat`,
`tensorflow` or `aiohttp==3.2.1`, none of which has a cp312 wheel either - which is why the error
named `tornado` and `futures`. Bare `pip install` that fails for the terminal's Python is now
completed for the notebook's kernel through `jupydroid-env pip`, after two lines that say so, and a
`pip uninstall` that removed nothing from the terminal's base is completed the same way
([ADR-0220](adr/0220-an-install-the-terminals-pip-cannot-complete-is-completed-for-the-kernel.md)).
On the tablet: the reported `pip install streamlit` ended `rc=0`, with the two lines above the
kernel's `Successfully installed ... streamlit-1.68.0 ...` and the package in
`files/spaces/base/pkgs-gnu` and nothing of it in `pkgs`; the cell printed
`STREAMLIT 1.68.0 /opt/gnu/python/bin/python3.12` and printed it again after a kill and relaunch;
`pip uninstall -y streamlit` printed the uninstall pair, removed it from the kernel, and the cell
failed with `ModuleNotFoundError: No module named 'streamlit'`; and `pip install tabulate` still
installed into `/pkgs` with the `Run: jupydroid-env pip install tabulate` hint, the kernel unable to
import it. The small-package frame (`pip install watchdog`) is where the two completion lines stay
on screen.

### GAP-248 — The stop button leaves a stale kernel

Reported by the user on the published build on SM-X216B, 2026-11-29, with no capture. After the stop
button is pressed, the kernel it should have ended is still shown, or still answers, as stale. The
report does not yet say which stop it was: the Space's Stop, the Running panel's kernel stop, or the
notebook's interrupt. Separately, in the same session, OpenCode's reading of the server shows a
kernel whose `execution_state` stayed `starting` until its first cell ran. The repair starts by
reproducing the report on the tablet with each stop, reading `api/kernels` and `ps -A` before and
after. It then checks the result against `GAP-234`'s and `GAP-238`'s stop fixes.

**Repaired.** Measured on `SM-X216B` with `scripts/stop-leaves-no-kernel-driver.sh`. The kernel that
survived was the **pre-started spare**: a notebook in a folder cannot bind it (a bound kernel keeps
the spare's root cwd), so the first session started its own kernel and left the spare. After the
notebook's stop the server held 0 sessions, and `GET api/kernels` still listed the spare at
`execution_state: "starting"` with no connection, `ps -A` still showed its `ipykernel`, and
`GET api/kernels/<id>` answered 200. The Space's Stop and the Running panel's stop each ended the
kernel they addressed; neither reached the spare, and the cull ADR-0080 left it to is disabled when
a Space's idle setting is `0`. The first session now settles the spare - bound, or ended with
`DELETE api/kernels/<id>` (ADR-0214, amending ADR-0080) - so every stop leaves no session, no
kernel, and no process. The notebook's Stop square is an **interrupt**, and the reading after it is
a kernel still listed and answering, which is what an interrupt is; the notebook's stop is the ⋮
menu's Shut Down Kernel (or Close and Shut Down), and that one leaves nothing.

### GAP-249 — A code cell's gutter covers the frame's top-left corner and sits half a line high

Reported on the latest published build, from a phone screenshot in portrait taken on 2026-12-08.
Every code cell has the same two faults:
- The line-number gutter paints over the cell frame's top-left. The frame's top border starts only
  where the code column begins, the rounded top-left corner is gone, and the left border shows
  only from about the last line down to the bottom-left corner, which is still rounded.
- Each line number sits about half a line above its code line, the same offset on every line
  (`1` above `import sys`, `3` above `sys.executable`).

The tablet's screenshot of 2026-11-29 shows a code cell (`import os` / `os.getc`) with all four
corners rounded and its numbers on their lines.

Repaired where it was measured, and the report's inference was wrong: this is not a regression from
the refactors of 2026-12-01 to 2026-12-04, it is the **wrap-off branch**, which the phone's capture
was in and the tablet's was not. With Wrap code lines off the gutter is a sibling of the field
(`GutterOverlay`, outside the horizontal scroll so it does not scroll away with the code), and that
sibling sat at the area's origin while the field's own background, border and inner padding were
applied to the *field* - so the gutter's background covered the frame's left side, and its numbers
were drawn one inner padding above the text they number. Both faults are that one cause. The frame
moved to the area that holds both children (`CodeCellArea`,
`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`), and the handles that belong to the
editable node - a flow's tag, a focus observer, a scroll - moved to their own parameter. Measured on
`SM-X216B`, 1280dp landscape at 240dpi: the cell's left edge is its border colour again and a
number's ink shares its line's row, in both wrap modes. The sibling shape is unchanged since the
branch shipped (`8a16b1dfc`, `e8d554b21`, 2026-09-15), so the two later refactors that touched the
file kept a fault that was already there.

### GAP-250 — Packages a `%pip` installed into a venv kernel are still squiggled as missing

Reported on the latest published build, from the same phone screenshot. On a notebook whose kernel
is a project venv (`sys.executable` → `/home/jupydroid/test1/.venv/bin/python`), the cell
`%pip install -q pandas 'scikit…'` prints `Note: you may need to restart the kernel`. The next
cell's `import pandas as pd`, `import sklearn as sk` and two `from sklearn… import` lines then run,
and `sk.__version__` prints, yet all four import lines keep a yellow squiggle. The `%pip` line
itself carries a red squiggle under `pip` and a yellow one under the rest, where `GAP-034` recorded
that a `!pip` cell gets no diagnostic at all. The likely reading is that the Space's `pylsp`
resolves imports against its own interpreter, not the kernel's venv. The repair starts by reading
the squiggles' messages (the finding a tap on a squiggle shows) and `pylsp`'s
`jedi.environment` for that notebook.

---

## 12. Glossary

In [`architecture/cross-cutting.md`](architecture/cross-cutting.md).