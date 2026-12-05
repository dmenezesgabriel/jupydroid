# JD-123 — The abbreviation rule checks the declarations the ledger says it does

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

## Outcome

A reader of `research/parity-ledger.md` and a run of `NoAbbreviatedNames` name the same set of
declarations, so the count JD-113 sweeps to zero covers every declared name the rule claims.

## Demo

The item changes no screen, so the item's demo is its measurement plus a smoke run that proves the
app still works; it runs on **`SM-X216B`** because it opens a Space and runs a cell, and an x86_64
emulator would echo the cell's source back (`FakeKernelGateway`,
[ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. On the host: `:detekt-rules:test` passes, the fixture's pinned findings include a type parameter,
   a type alias and a destructuring entry, and a throwaway declaration of each kind makes
   `:app:detektDebug` fail closed.
2. On the host: the census read off the thirteen per-compilation detekt reports with every
   `detekt-baseline-*.xml` moved aside reports the same `NoAbbreviatedNames` total as the
   four-visitor rule did — the widened predicate finds no declaration the old one missed in this
   tree.
3. On the tablet, from a cold start: launch, open the `base` Space, open a seeded notebook, run
   `print(6 * 7)` and see `42` from the real kernel.
4. Kill and relaunch: the notebook reopens with the saved `42`, and running the cell again answers.

Evidence (screenshots, dumps, `maestro.log`, `logcat`) stays local and is never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)); the commit body
carries the census total and what the frames showed.

## Who else implements this

**Every reference gets a row, including the ones that do not have it.** Verified in
[`../research/parity-ledger.md`](../research/parity-ledger.md) §Object calisthenics by reading the
configurations, not by memory; the pinned SHAs are in [`../README.md`](../README.md).

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | `switch-exhaustiveness-check: error` in its ESLint config | Exhaustive `switch` arms; no naming rule |
| `vscode` | ABSENT | `naming-convention` limited to PascalCase classes | Type/class casing, not abbreviation |
| `vscode-jupyter` | ABSENT | prettier + `@typescript-eslint` defaults | Formatting rules only |
| `intellij-community` | ABSENT | `.editorconfig` + fatal-errors-only Qodana profile | Formats names; no abbreviation dictionary |
| `termux-app` | ABSENT | `.editorconfig` + Android lint defaults | No naming rule |
| `winlator` | ABSENT | no lint configuration | No workflows, no lint |
| `jediterm` | ABSENT | `ij_any_else_on_new_line` places the `else` | Placement, not naming |
| the shipped rootfs | n/a | a Python artifact the gates watch | Not a watcher (`AUD-011`) |

**Count:** 0 of 7 enforce an abbreviation rule; none offers a predicate to port. The authority is
this repository's own stated style (`AGENTS.md`, code style: "No abbreviated tokens in declared
names — spell the name out"), so the task is agreement between the rule and the ledger, not a port.

## Implementation inventory

No reference has the rule, so the inventory is ours.

| Concern | File |
|---|---|
| The predicate, one finding per named declaration | `detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoAbbreviatedNames.kt` |
| What counts and what does not, pinned as Kotlin | `detekt-rules/src/test/resources/cases/AbbreviatedNames.kt` |
| The pinned total and the names' lines | `detekt-rules/src/test/kotlin/com/jupydroid/detekt/NoAbbreviatedNamesTest.kt` |
| Activation and the enforced dictionary | `config/detekt/detekt.yml` (`jupydroid.NoAbbreviatedNames.abbreviations`) |
| The claim this item aligns the rule with | `docs/research/parity-ledger.md` §Object calisthenics, the rule table's `NoAbbreviatedNames` row |
| The ratchet, one per compilation | `app/detekt-baseline-{debug,debugUnitTest,debugAndroidTest}.xml`, `extension-api/…`, `extensions/{git,ai}/…`, `detekt-rules/…` |
| The census that moves the baselines aside | `scripts/read_calisthenics_census.py` (the `NoAbbreviatedNames` total is read off the same reports) |
| The gate that runs it | the per-compilation detekt tasks named in `.pre-commit-config.yaml` |

## Trade-offs and what we adopt

The direction the audit left to this item is widen, not narrow: `AGENTS.md` says *declared names*,
the audit's answer was "all named declarations", and narrowing the ledger would leave type
parameters, type aliases and destructuring entries unchecked with no reason stated.

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Which declaration kinds | the four overridden kinds (class/object, function, property, parameter) vs every `KtNamedDeclaration` | A hand-listed set drifts from the claim and needs a new visitor per kind; the PSI dispatch is the definition Kotlin already has | one `visitNamedDeclaration`, which the PSI routes every named declaration through |
| Where the definition lives | restate the kind list in the ledger vs name the PSI type | A restated list is prose that can drift again; the type is executable and the fixture pins it | the ledger names `KtNamedDeclaration` and the kinds; the fixture pins what it reaches |
| Narrowing instead | keep the rule and drop "type parameter" from the ledger | Half the named declarations go unchecked on a claim nobody made | Widening: no `KtNamedDeclaration` is exempt without a measured reason |

## Gap analysis — what we already have vs the references

| Concern | Ours today | Best reference | Gap |
|---|---|---|---|
| The predicate | `NoAbbreviatedNames.kt` visits `KtClassOrObject`, `KtNamedFunction`, `KtProperty`, `KtParameter` | none has one | present and **partial** — type parameter, type alias and destructuring entry are unvisited |
| The claim | the ledger's rule table says "a declared name (function, property, parameter, class, type parameter)" | — | present and **wider than the code** |
| The fixture | `AbbreviatedNames.kt` pins the four kinds and the carve-outs | — | present and partial |
| The debt | 151 `NoAbbreviatedNames:` ids across the eleven baselines | — | suppressed by the ratchet; JD-113 sweeps it |

## Deviations

- **No reference port.** None of the seven has the rule; the predicate is `AGENTS.md` as Kotlin.
- **Import aliases stay out.** `KtImportAlias` is not a `KtNamedDeclaration` and the PSI does not
  route it through `visitNamedDeclaration`, so "every named declaration" is exact without an
  exemption. No import alias is declared in this tree.
- **No new baseline id.** If the widened kinds carry a dictionary token anywhere, the code is
  renamed in this item rather than baselined; the measurement says none does.

## Open decisions

All settled before the work began:

- **Widening, not narrowing** — the ledger's claim is the rule's mandate, and the PSI supplies the
  mechanism.
- **One visitor, not three** — `visitNamedDeclaration` is the dispatch every named declaration
  already passes through; see
  [ADR-0190](../adr/0190-an-abbreviated-name-is-checked-on-every-declaration-the-psi-dispatches.md).
- **The census count** — produced from the per-compilation reports with the baselines aside; the
  commit body quotes the command and the total JD-113 starts from.

## Surface

| Layer | Files |
|---|---|
| `detekt-rules` | `NoAbbreviatedNames.kt` (one visitor), `AbbreviatedNames.kt` (three new kinds), `NoAbbreviatedNamesTest.kt` (count and lines) |
| `config/` | `config/detekt/detekt.yml` (unchanged) |
| baselines | unchanged — no finding is added or removed |
| `docs/research/` | `parity-ledger.md`, the rule table's `NoAbbreviatedNames` row |
| `docs/adr/` | `0190-an-abbreviated-name-is-checked-on-every-declaration-the-psi-dispatches.md` |
| unit tests | `:detekt-rules:test` is the oracle |
| instrumented tests | none new; `compileDebugAndroidTestKotlin` stays in the gate and the demo runs on the tablet |
| `.maestro/` flow + `scripts/` driver | the demo reuses `.maestro/run-cell-real-kernel.yaml` plus a local relaunch flow; the evidence is local |

## Tasks

One TDD unit (red → green → refactor), one conventional commit.

- [x] T1 — Red: the fixture carries a type parameter, a type alias and a destructuring entry and the
  pinned count and lines expect them; green: one `visitNamedDeclaration` replaces the four
  visitors; the ledger row and ADR-0190 state the set; the gate-level probe, the census and the
  Demo run.

## Out of scope

- `JD-113` — renaming the 151 declared names that carry an enforced dictionary token; its own item,
  and it starts from the total this item measures.
- `KtImportAlias` — not a `KtNamedDeclaration`; nothing to reach.
- Any other rule's predicate or fixture; `NoElse`, `NestedControlFlowDepth` and `OneDotPerExpression`
  are unchanged.
