# ADR-0208 — A UI write is dispatched to the screen's thread, and the check it makes stays under the one monitor

Status: accepted
Date: 2026-12-07

## Context

`NotebookHistory.commit` handed a recalled entry to the caller's `into` **inside** `synchronized(state)`
(`app/src/main/java/com/jupydroid/app/ui/editor/NotebookHistory.kt`), and the walk it ends runs on the
notebook's kernel scope — `applicationScope`, a `Dispatchers.IO` pool
(`.../ui/editor/NotebookKernel.kt`). `into` is `FocusedCellInput.replaceAll`
(`.../ui/editor/FocusedCellInput.kt`), which resolves the attached `TextFieldState` and edits it; that
field is a Compose `mutableStateOf` whose `attach` and `detach` are the screen's, registered by a
`DisposableEffect` while the cell holds the caret. So the screen's own text field was written from a
pool thread.

Nothing crashes. Compose accepts a snapshot write from any thread, which is what kept this a reading
of the code rather than an incident. What the write loses off the screen's thread is the ordering a
caret and a debounce depend on: `attach`/`detach` and the field's own report are the screen's, so a
write arriving from the pool can land against a field the screen has already replaced.

The obvious repair — move the write out of the monitor — is refused. The monitor is there because
`reset()` (a keystroke's debounced report, a caret leaving the cell) arrives on the screen's thread
and would otherwise land between the generation check and the write, moving an old walk's entry into
the cell focus moved to (ADR-0185's multi-field shape, and the invariant `NotebookHistory`'s own
tests pin).

## Decision drivers

- The field belongs to the screen. `FocusedCellInput` attaches and detaches it from a
  `DisposableEffect`; a write from anywhere else is ordering the screen cannot see.
- The generation check and the write are **one step**. They must not be split to reach a dispatcher.
- No suspension under a monitor (ADR-0185), so the dispatch cannot be taken while `state` is held.
- One rule, in the class. Both screens that walk a kernel's history — the notebook and the console —
  reach this class, and the console's walk already runs on main. A rule per caller means the next one
  gets it wrong.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Dispatch the commit to the screen's dispatcher, check and write under the monitor | One place holds the rule; the dispatch is outside the monitor so nothing suspends under it; the field is edited on the thread that owns it | One extra hop for the console, which was already on main |
| Make the walk run on `Dispatchers.Main` | No dispatch at all | Puts the `executionHistory` websocket round trip and its deserialisation on the screen's thread, against ADR-0174's rule for work that outlives a screen |
| Leave the write where it is and document it | No code | The field is written from a pool, which is the defect |
| Write after the monitor, checking the generation twice | The write stays off the screen's thread | Two checks are two steps; a reset between them is the race the monitor exists for |
| A `Mutex` held across the dispatch | Reads as one step | A monitor cannot be held across a suspension, and `reset()` is a synchronous call on the screen's thread — it could not wait on a suspending lock |

## Decision

`NotebookHistory` takes the screen's dispatcher as a constructor parameter, defaulting to
`Dispatchers.Main`, and `commit` dispatches to it and then takes the monitor:

```kotlin
withContext(screenDispatcher) {
  synchronized(state) {
    if (generation != mine) return@withContext
    wrote.set(entry)
    into(entry)
  }
}
```

The dispatch is outside the monitor and nothing inside it suspends. The generation check, the
`wrote` marker and the write stay one step, so the reset race is closed exactly as before; and both
ends of that invariant now run on the same thread, so the ordering the screen sees is the ordering
the walk took.

The parameter is injected rather than read from the global: a test that has to prove *which* thread
ran the write points it at a real one, and a class that reaches for `Dispatchers.Main` hides that
decision from its own test. Production passes nothing.

## Consequences

- A UI write a background collaborator performs is main-confined at the one place that performs it;
  no caller learns that the write hops threads.
- `NotebookHistoryTest.theEntryReachesTheCellOnTheScreensThread` pins the thread with two real
  executors; a dispatcher that ran work inline would answer with the walk's thread and pass nothing.
- The race survey still reads the fields `LOCKED` — the monitor is unchanged — and `wrote`
  `CONFINED`, so the audit that found the site still sees it confined.
- A future caller with a different screen dispatcher passes it; none of the screens does.
