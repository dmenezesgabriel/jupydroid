# JD-121 — A runtime series alternates a Stop with a killed server

Milestone: `M13` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A five-start runtime-growth run proves a killed server's `run/` is cleared at the start after **every**
kill, not once in five, and each `clearRuntime` test names the entry types it can actually fail on.

## Demo

On the tablet (`SM-X216B`, the only device with a rootfs), from the Spaces home with the debug build
under test installed:

1. `ANDROID_SERIAL=<serial> scripts/footprint-runtime-growth-driver.sh jd121-alternating 3` — an odd
   count, so the run holds five starts: three the caller asked for, then the kill cycle and the start
   that proves its clear.
2. Read the five `cycle-*/ended.txt`: they alternate `stop`, `force-stop`, `stop`, `force-stop`, `stop`.
3. Every cycle's `cell.txt` carries `RUNTIME-OLDEST`/`RUNTIME-NEWEST` stamped at or after its
   `START-EPOCH`, so neither an early kill nor the last one left an entry behind.
4. `python3 scripts/check_runtime_freshness.py <out>` exits 0, and `python3 scripts/read_runtime_growth.py
   <out>` prints the `ended:` series and the directory readings.
5. The per-cycle screenshots (`01-spaces-home`, `03-notebook`, `04-growth-output`), UI dumps and
   `logcat.txt` are kept under the local evidence root and looked at ([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

The item is not `shipped` until this has been run on that device; the commit body quotes the five
`ended.txt` lines and the freshness check's output.

## Who else implements this

The question is the fidelity of **our own** footprint harness, not a capability a reference ships: none
of the pinned clones carries a five-start driver that alternates a graceful Stop with a force-stop to
prove a runtime directory's clear. The J5 runtime audit is
[`research/parity-ledger.md`](../research/parity-ledger.md)'s record; this item changes how that record
is produced, not what it measures.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12` | ABSENT | — | The server and `jupyter_client` own `run/`; no footprint driver exists. |
| `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff` | ABSENT | — | Measures its own startup (`prof-startup`), not a notebook runtime's directory. |
| `vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155` | ABSENT | — | Uses `jupyter_client`; no growth series. |
| `intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` | ABSENT | — | Measures its own indices and disposals, not `run/`. |
| `termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4` | ABSENT | — | A terminal, not a notebook host. |
| `winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40` | ABSENT | — | Measures its container's storage in a dialog, not a growth series. |
| the shipped rootfs (`jupyter_client`, `jupyter_server`) | ABSENT | — | Cleans up only its own files on the graceful path; no driver. |

**Count:** 0 of 7. Nothing to port; the series' shape is ours and the item repairs its fidelity.

## Implementation inventory

No reference is FULL or PARTIAL, so there is nothing to open.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| How a measured cycle ends | today's driver → one kill selected by `KILL_CYCLE=$((CYCLES + 1))`; the item → a kill on every second cycle | one kill proves one clear; alternating proves the clear after every kill and, with an odd count, ends on the Space's own Stop | alternating by cycle parity: the property under test is the clear after a kill, and one sample of it is not the property |
| What `<cycles>` counts | the caller's starts before the appended kill and recovery (today); the total starts | the first keeps the documented reproduction (`<label> 3` → five readings) and needs an odd count; the second reads more plainly but changes a published command | keep `<cycles>` and the appended pair, and require an odd count so the pair is always kill → recovery |
| What the JVM test names | `clearRuntime_removesEveryEntryAFormerServerLeftAndKeepsTheDirectory`, whose body writes regular files and a nested directory only | a broad name claims coverage the JVM cannot lose: it deletes a Unix socket and a FIFO correctly, so that half cannot fail there (ADR-0128's amendment) | name the regular files and directories it writes, and point the KDoc at `SpaceRunClearDeviceTest` for the sockets and FIFO |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A run whose every kill is followed by a fresh start | `scripts/footprint-runtime-growth-driver.sh` kills cycle `CYCLES + 1` only; the JD-114 close recorded stop, stop, stop, force-stop, stop | none ships this driver | present but partial: the clear after a kill is proved once |
| The JVM test's stated coverage | `app/src/test/java/com/jupydroid/app/data/space/SpaceDirsTest.kt` writes regular files and names "every entry" | `ADR-0128`'s amendment names the device half | present but overclaimed |
| The clear itself, every entry type | `SpaceDirs.clearRuntime()` with `Files.newDirectoryStream` + `deleteTreeUnlinkingLinks` | — | complete ([ADR-0128](../adr/0128-a-spaces-server-starts-with-an-empty-run.md)) |

## Deviations

None.

## Open decisions

None. Which cycle ends killed is settled by the measured red reading (stop, stop, stop, force-stop,
stop) and by the property the series exists to prove.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | untouched |
| `domain/port` | untouched |
| `data/<mechanism>` | untouched — `SpaceDirs.clearRuntime()` is ADR-0128's |
| `data/fake` | untouched |
| `ui/<screen>` | untouched |
| `di/AppContainer` | untouched |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/SpaceDirsTest.kt` |
| instrumented tests | untouched — `SpaceRunClearDeviceTest` already owns the sockets and FIFO |
| `.maestro/` flow + `scripts/` driver | `scripts/footprint-runtime-growth-driver.sh`; the verdict is `scripts/check_runtime_freshness.py` and `scripts/read_runtime_growth.py` |

## Tasks

- [x] T1 — The series alternates: red as the JD-114 evidence (`stop, stop, stop, force-stop, stop`) and
  the driver's single `KILL_CYCLE`; then parity in `run_cycle`, an odd-count guard, the header stating
  the series' shape, the JVM test named for the entries it writes, and the five-start demo on the
  tablet with `check_runtime_freshness.py` exit 0.

## Out of scope

- The clear mechanism and its device test: shipped by JD-114 at `a2dcdf616`
  ([ADR-0128](../adr/0128-a-spaces-server-starts-with-an-empty-run.md)).
- The growth and import numbers themselves: `read_runtime_growth.py` and
  `read_import_profile.py` report them unchanged; this item changes the series' shape, not what each
  cycle measures.
