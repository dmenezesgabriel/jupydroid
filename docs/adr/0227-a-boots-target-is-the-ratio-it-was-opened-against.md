# ADR-0227 — A boot's target is the ratio it was opened against, and the figure is reported, not rounded

Status: accepted
Date: 2026-12-11

## Context

`JD-144` was opened against a measured warm boot of **8.846 s** and stated its outcome as "a third of
the wait it costs today": `8.846 / 3`, rendered as **≤ 2.95 s**.

The item's first task re-read the baseline on the tree it was to be built on - the proot that ships
now - and got **6.911 s**, a third of which is 2.30 s. It left the choice open in as many words:
"whether the target stays ≤ 2.95 s (43 % of this baseline) or follows the arithmetic is this item's
own decision to record in its ADR". So the figure the item is judged by was always this item's to fix,
and the only thing it could not do was quietly move it to whatever came out.

## Decision drivers

- The row's claim is a **capability**: a Run becomes usable in about a third of the wait it had.
- A number a reviewer can re-derive beats a number that matches the result.
- The device's own spread is part of the measurement: five warm starts of the same build spread by
  ±0.06 s, and a pair of sides taken minutes apart has read 0.26 s apart with nothing changed.

## Decision

The item is judged on the ratio it was opened against - **a third of the 8.846 s baseline** - read on
the warm Stop-then-Run pair, five starts, the debug build the demo installs. What it reports is the
median it measured, to the millisecond, beside every start; the two-decimal third (2.95 s) is
reported as the arithmetic and **not** claimed as met.

Measured after the work, `SM-X216B`, `scripts/warm-start-driver.sh --starts 5`:

| Build | Starts (ms) | Median | Of the 8.846 s baseline |
|---|---|---:|---:|
| debug (the demo's) | 3000 / 2916 / 3024 / 2903 / 2980 | **2980** | 33.7 % |
| release (signed with the debug key, not debuggable) | 3017 / 3006 / 3151 / 2893 / 2903 | **3006** | 34.0 % |

**2.98 s**, 0.03 s above the 2.95 s the arithmetic gives and inside the ±0.06 s the same build spreads
by. The release build was measured to answer the level question and did not answer it: the two builds
read the same here, where T2 (`12f64e4ea`) had bounded a 0.26 s difference at a 6.5–7.4 s boot.
Nothing is claimed about the log level's effect at this length, and the series stays on the debug
build the demo installs rather than moving to the flattering side.

## Consequences

- The item ships claiming **a third of the wait it cost when it opened** (33.7 %), and its commit body
  states the 0.03 s it did not reach. A later reader does not have to reconstruct which of the two is
  the claim.
- The remaining cost is named and owned elsewhere: `jupyter_ai_persona_manager`'s import is **0.69 s**
  of the boot's import phase (its own `-X importtime` profile on the tablet: `base_persona` 0.507 s,
  `awareness_models` 0.131 s, `jupyterlab_chat` inside them), and `jupyter_server` offers no setting
  that defers an extension app's load. Taking it means deferring that extension's lifecycle - its
  imports, its handlers and its `PersonaManager` trait - behind the socket, which is a second
  substitution of the kind [ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md)
  documents, with Chat as the surface at risk. It is filed as its own item, as
  [ADR-0224](0224-warming-the-extensions-a-start-imports-is-measured-and-declined.md) already said it
  would have to be.
- **This forbids** quoting a two-decimal target as met when the median is above it, and re-reading a
  baseline mid-item without recording which baseline the claim is against.
