# ADR-0189 — A callable reference is a call site, and a composable naming a ViewModel method is a UI event

Status: accepted
Date: 2026-12-05

## Context

The call graph defined a call site as a `KtCallExpression` in two places:
`UiEventCensus.entriesIn` collected calls inside a `@Composable`, and
`WalkNodeShape.ownedCallsOf` returned the calls a walk node owns. A `::` reference is neither, so
`viewModel::editCell` and `viewModel::cellFocusChanged`
(`app/src/main/java/com/jupydroid/app/ui/editor/EditorScreen.kt`) were not UI events, and their
bodies were never walked: the enclosing `EditorScreen(...)` call is opaque under the stdlib-only
classpath, so the stored report carried the reference only as text inside an opaque line and no
`node …EditorViewModel.editCell` existed. `ContextWalk` shared the same calls-only list.

This is one wrong predicate with two symptoms, not two defects: a call site that names a callable
is a call **or** a callable reference, and Kotlin PSI has exactly those two shapes. Patching the
census and the walk separately would leave the definition in two places still.

## Decision

A call site is any expression that names a callable: a call (`KtCallExpression`) or a callable
reference (`KtCallableReferenceExpression`). One front end resolves both —
`CallGraphSession.resolveCallsite` caches the symbol per expression — and one predicate,
`CallSiteShape.sitesIn`, decides what a site is: the census collects each file's sites with it, and
`WalkNodeShape.ownedSitesOf` filters it to the sites one node owns, which both walkers
(`CallGraphWalk`, `ContextWalk`) read, so the graph and the contexts cannot disagree on what a site
is. A reference inside
a `@Composable` to a public method whose owner ends in `ViewModel` is a UI-event entry point,
exactly as a call is. A reference the front end cannot resolve is an opaque edge, never dropped
(ADR-0184); a property reference has no body and lands where an unresolved callee does.

## Consequences

Measured on the tree this decision lands on, old predicate then new:

| Reading | Before | After |
|---|---|---|
| Entries | 892 | 924 |
| `UI_EVENT` | 28 | 60 |
| Resolved edge occurrences | 35,504 | 42,752 |
| Leaves | 14,959 | 16,956 |
| Opaque occurrences | 39,520 | 43,683 |
| Race: `DISPATCHER_CONFINED` / `INHERITED_UNRESOLVED` | 217 / 101 | 274 / 43 |

- `EditorViewModel.editCell` is an `entry UI_EVENT` block of its own and `ContextWalk` reaches it
  under the main-thread context a recomposition carries.
- The context pass reads the same sites, so the 57 newly determined sites are the reference paths
  that previously inherited nothing — a conservative direction is lost, not gained. The survey's
  one `UNCONFINED` (`incrementedName.counter`, a local of one call whose `takeIf` lambda reads it)
  is present before this change too; it is a hand-read candidate, not a repair this ADR makes
  (ADR-0186 already says the survey's boolean is not a gate).
- The predicate stays fixture-pinned, which is the gate that exists (ADR-0186):
  `EntryPointCensusTest.eachFamilyFindsItsPositiveAndNothingElse` writes both shapes down in
  `call-graph/src/test/resources/cases/EntryPoints.kt`, and `CallableReferenceWalkTest` holds the
  edge, the propagated context, the property leaf and the unresolved opaque edge in
  `call-graph/src/test/resources/callables/`.
- What would change it: a callable-naming expression PSI adds beyond these two. Until then the
  dispatch is a closed set and should stay one method, not a registry.
