# ADR-0190 — An abbreviated name is checked on every declaration the PSI dispatches

Status: accepted
Date: 2026-12-05

## Context

`AGENTS.md` (code style) says "No abbreviated tokens in declared names — spell the name out".
`NoAbbreviatedNames` (`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoAbbreviatedNames.kt`)
enforced that on four visitors — `KtClassOrObject`, `KtNamedFunction`, `KtProperty` and
`KtParameter` — while the rule table in `docs/research/parity-ledger.md` said the predicate covered
"a declared name (function, property, parameter, class, type parameter)". A type parameter is a
`KtNamedDeclaration` the four visitors never reached, and so are a type alias and a destructuring
entry. The rule and the record of it disagreed, and the census the ledger prints counted the
narrower set.

The Kotlin PSI already owns the definition. `KtVisitor` routes `visitClassOrObject`,
`visitNamedFunction`, `visitProperty`, `visitParameter`, `visitTypeParameter`, `visitTypeAlias` and
`visitDestructuringDeclarationEntry` through `visitNamedDeclaration`; `KtImportAlias` is not a
`KtNamedDeclaration` and is not routed there. A constructor *is* routed there but has no name
identifier of its own — its `name` is the class's — so counting it would report the class twice
under a signature the ratchet does not hold.

Measured on the tree this decision lands on, with the enforced dictionary, every
`detekt-baseline-*.xml` aside and the throwaway probe deleted: the four visitors report **202**
`NoAbbreviatedNames` findings and the one `visitNamedDeclaration` reports **202** too. No type
parameter, type alias or destructuring entry carries a dictionary token today. (The eleven
baselines hold 151 ids, fewer than the 202 findings, because detekt stores one id per signature and
several declarations can share one; the census counts findings, not ids.)

## Decision drivers

- One definition of "declared name": the one Kotlin's PSI already implements, not a list the rule
  and the ledger each maintain.
- The committing session must be able to re-measure the predicate, not read a prose copy of it.
- A finding names something the source wrote; a constructor writes no name.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep the four visitors, narrow the ledger | No rule change | Leaves type parameters, type aliases and destructuring entries unchecked on a claim nobody made, and needs a visitor per future kind |
| Add three visitors (`visitTypeParameter`, `visitTypeAlias`, `visitDestructuringDeclarationEntry`) | Small diff | The kind list stays in the rule and drifts again when Kotlin adds a named declaration |
| One `visitNamedDeclaration`, gated on the declaration's own `nameIdentifier` | The PSI is the definition; a future named declaration is checked without an edit; constructors cannot double-count | One indirection through the visitor's dispatch, which the rule's comment states |

## Decision

`NoAbbreviatedNames` overrides `visitNamedDeclaration` once. It checks a declaration when
`nameIdentifier` is non-null — the source wrote a name there — and reports at that identifier. The
ledger's row names `KtNamedDeclaration` and the kinds it reaches, so the prose can be checked
against the type.

## Consequences

Easy: the rule cannot drift from the ledger on the kind list; adding the type parameter, type alias
and destructuring entry costs no new visitor; the fixture pins a constructor that must not be
counted twice.

Hard: a reader who assumed "one visitor per kind" has to follow the PSI's dispatch once. The rule
now fails closed on declarations the old rule never saw, so `JD-113`'s sweep starts from a predicate
that includes them — today the same 202 findings, measured rather than assumed.

`detekt-rules/src/test/resources/cases/AbbreviatedNames.kt` pins the counted and uncounted cases:
the four old kinds, the three new ones, and the constructor that inherits its class's name.
