# JD-124 — The release APK's size reads what was measured

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A reader of `research/parity-ledger.md` and `architecture.md` sees the unsigned release APK's size as
the payload reading printed it — not a remembered number — and the ledger names the reading beside it,
so the figure can be checked instead of trusted.

## Demo

Nothing on screen changes, so this item runs no Maestro flow: its demo is the reading that produced the
figure and the two rendered lines, on the host (the standing an item that ships no app capability
closes on, [ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)). The artifact
is the built unsigned release, `app/build/outputs/apk/release/app-release-unsigned.apk`, whose own zip
table is 221,868,421 bytes.

1. `python3 scripts/read_apk_payload.py app/build/outputs/apk/release/app-release-unsigned.apk`
   prints `apk_bytes: 221868421`, assets 139 entries / 165.1 MB and dex 4 / 54.2 MB — the numbers the
   payload reading `83832de45` recorded, with `isMinifyEnabled = false` at `app/build.gradle.kts:95`.
2. Read the J4 paragraph in `docs/research/parity-ledger.md` and `GAP-223` in `docs/architecture.md`:
   both give the unsigned release as 221.9 MB, and the ledger names
   `scripts/read_apk_payload.py` beside it.
3. `grep -n "159.3" docs/` answers nothing.

## Who else implements this

**Every reference gets a row, including the ones that do not have it.** No reference ships this
repository's measured payload ledger, so there is nothing to compare an API or a screen against;
each row is the reading of its tree that no such record exists.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | — | ships no measured payload ledger of its install artifacts |
| `vscode@3f3380c668d0` | ABSENT | — | same |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | same |
| `intellij-community@406a27a8da07` | ABSENT | — | same |
| `termux-app@3df69d1da197` | ABSENT | — | same |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | ABSENT | — | the runtime ships no documentation |

**Count:** 0 of 7. The references answer nothing here: the fact belongs to this repository's own
record, and the only authority for it is the reading.

## Implementation inventory

No reference implementation exists to port. The files the executing session must open:

| Concern | Files |
|---|---|
| the wrong figure and its reading | `docs/research/parity-ledger.md` (J4, "the built debug APK is 244.5 MB and the unsigned release 159.3 MB") |
| the wrong figure in the gap row | `docs/architecture.md` (`GAP-223`) |
| the reading that produces the figure | `scripts/read_apk_payload.py`, `scripts/footprint-artifacts-driver.sh` |
| the build's minify flag | `app/build.gradle.kts:95` |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| the figure's source | our own record: a size carried from an earlier build → a size the payload reading printed | a remembered number cannot be checked and drifted 62.6 MB from the artifact | the reading's `apk_bytes`, 221,868,421, because it is the artifact's own measure |
| how the ledger names its source | a commit SHA → the SHA points at one build; a script + byte count → a reader reruns it in a fresh clone | the SHA is precise but ephemeral; the script is durable but its fresh run measures a newer build | `scripts/read_apk_payload.py` beside the byte count, because the ledger's job is the measurement and its reproducible path |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| J4's release size | `docs/research/parity-ledger.md` gives 159.3 MB | none | wrong figure; the reading is not named |
| GAP-223's release size | `docs/architecture.md` gives 159.3 MB | none | wrong figure |
| the rest of the reading | debug 244.5 MB, installed 222.3 MB, assets 165.1 MB, dex 54.2 MB in 4 files | none | correct; untouched |
| the reproduction path | the J4 command block names `footprint-artifacts-driver.sh` and `read_apk_payload.py <apk>` | none | present, so the ledger only needs to name it |

## Deviations

None. The debug and dev36 figures stay as the same reading recorded them; they are not this item's.

## Open decisions

None. The origin of 159.3 MB is not recoverable from the tree, and the repair does not need it: the
artifact and the reading settle the figure.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | — |
| `di/AppContainer` | — |
| unit tests | — |
| instrumented tests | — |
| `.maestro/` flow + `scripts/` driver | — (no screen changes; the reproduction is `scripts/read_apk_payload.py`) |

## Tasks

- [ ] T1 — both lines carry 221.9 MB and the ledger names the reading; verified by the reader's
  `apk_bytes` line, both rendered lines read, and `grep -n "159.3" docs/` answering nothing.
  Commit `docs(audit)`.

## Out of scope

- Shrinking the release (arm64 only, minified, one rootfs delivery) — [`JD-117`](../backlog.md), which
  re-measures these figures when it ships.
- Rebuilding the debug APK to today's size: the 244.5 MB reading and `dev36`'s 244.5 MB are the same
  build's, and a rebuild would measure a different artifact than the one the ledger records.
