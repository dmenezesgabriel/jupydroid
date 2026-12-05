# ADR-0186 — The call-graph walk stays a measurement and its fixtures are the gate

Status: accepted
Date: 2026-11-30

## Context

`AUD-016` built `:call-graph` ([ADR-0184](0184-the-call-graph-is-walked-by-a-standalone-analysis-api-session.md)):
a standalone Analysis API session that resolves every call and walks 716 entry points to their
leaves, plus a race survey that gives every shared mutable site a confinement verdict
([ADR-0185](0185-a-shared-mutable-site-is-confined-by-the-mechanism-its-invariant-needs.md)). The
audit's last task asks whether any part of that tree-level output becomes a gate, decided on its
measured cost and stability.

The cost, measured on the committed tree with `/usr/bin/time -v`, two runs each:

| Run | Wall clock | Peak RSS | Report | Two runs |
|---|---|---|---|---|
| `:call-graph:walk --args="--all"` | 1:09.86, 1:15.23 | 128 MB | 25.6 MB | byte-identical (`sha256 18f9fdb3…`) |
| `:call-graph:walk --args="--races"` | 3:22.18, 3:16.95 | 128 MB | 389 KB | byte-identical (`sha256 d24c7993…`) |

The table is the T4c read, before the two fixes the verdicts found; the fixes add one resolved edge,
and [`docs/research/parity-ledger.md`](../research/parity-ledger.md) carries the final tree's
34,332.

The gate question is not only cost. The survey's only tree-level boolean is its `UNCONFINED` count,
and that count is not a sound pass/fail: the first full read was `unconfined=0` while **17 real
races existed**. They were `INHERITED_UNRESOLVED` — reached through an injected scope parameter with
no default to resolve — and a hand read of the 53 production unresolved sites found them. A gate on
`unconfined=0` would have been green on a tree with 17 races, so it would have certified the class
the audit actually found as absent.

## Decision drivers

- A gate must fail when the thing it guards appears; a green gate that cannot see the finding is
  worse than no gate.
- The commit gate is per commit, and the survey costs over three minutes on the build host.
- What must not regress is the *predicate* — what counts as an entry point, an edge, a site and a
  confinement — and that is fixture-pinned and cheap to test.
- A measurement must stay cheap to change; a baseline of today's unresolved count rots with every
  new injected scope.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Commit gate on `unconfined=0` | A determinable race fails before it lands | Over three minutes per commit; the 17 races the audit found would have passed it |
| CI job on `unconfined=0` | No per-commit tax; still catches determinable races | The same false assurance, now in a green job that says "no races" while the hand-read class is invisible |
| A ratchet on `inherited_unresolved` | Forces a hand read when the unresolved set grows | The count moves with every new injected scope; a baseline rots, and the hand read is the audit's job, not CI's |
| Fixture tests as the gate, the survey on demand | Cheap, deterministic, tests the predicates; the tree measurement stays an audit act | A new determinable race is caught by the next audit, not by CI |

## Decision

No part of the tree-level walk or survey becomes a gate. `:call-graph:test` — the fixture Kotlin
that pins every entry-point predicate and every confinement verdict — is in the commit gate's
`unit-tests` hook and stays there. The walk and the survey remain on-demand measurements whose
commands and outputs live in [`docs/research/parity-ledger.md`](../research/parity-ledger.md). The
stdlib-only classpath stays too: the opaque share measures the framework boundary, not a hole in
our own graph ([ADR-0184](0184-the-call-graph-is-walked-by-a-standalone-analysis-api-session.md)).

## Consequences

- A new determinable race is not caught by CI; it is caught by the next audit, or by the hand read
  the survey's `INHERITED_UNRESOLVED` list prompts. That is the cost accepted knowingly.
- What would change the decision: resolving the injected-scope parameter that causes the unresolved
  sites, so the survey's verdict covers the class the 17 races came from. Then a CI ratchet on
  `unconfined` becomes worth its cost; until then it would be false assurance.
- The fixture tests are the ratchet that exists today: a change to the classifier or the walk that
  loses a verdict fails a unit test before it lands.
