# ADR-0185 — A shared mutable site is confined by the mechanism its invariant needs

Status: accepted
Date: 2026-11-30

## Context

`AUD-016`'s race survey left 53 production sites whose access context the walk could not resolve;
read by hand, 17 of them are reached by two threads with no common lock. They come in two shapes:
containers mutated from both the screen (main) and the kernel pipeline (`kernelScope`, a
`Dispatchers.IO` pool), and single references written on one and read on the other.

The references own a repair vocabulary — throttle, debounce, exponential backoff, queue limits,
conditional updates — but no mechanism, and nothing in this tree owned one either. The survey can
only see confinement it can read: a declared kind it treats as confined by construction
(`ATOMIC`, `CONCURRENT`, `STATE_FLOW`, `SHARED_FLOW`, `CHANNEL`, `COMPOSE_STATE`), or a lock that
every access path holds (`synchronized(x)` / `x.withLock`). A fix the survey cannot read leaves the
audit that found the race still reporting it.

## Decision drivers

- **The invariant, not the site.** Several sites are one invariant across two fields — a set of
  attached sessions and the sockets they were attached under, a breakpoints map and its
  ever-armed set — so a patch per site would leave the pair racy.
- **Order is behaviour.** `KernelSessionRegistry.all` feeds `running()`, which lists sessions in
  the order the server created them.
- **No monitor across a suspension.** `CellDumpCache`'s read-modify-write contains a socket round
  trip, so no monitor can hold it.
- **A measurement must stay readable.** The mechanism has to produce a verdict the survey prints,
  or the next audit re-finds the race.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Monitor per collaborator, atomics for single references, a concurrent map where the critical section suspends | Reads `LOCKED`/`CONFINED`; keeps ordering; never suspends under a monitor; a compound update stays one step | Three shapes to know, each with its rule |
| Immutable snapshot per collaborator in an `AtomicReference` | One mechanism, lock-free, every site `CONFINED` | A record type per collaborator and an allocation per write; every reader changes |
| Concurrent collections everywhere | One kind | `ConcurrentHashMap` loses the registry's insertion order, and the two-field compound steps still need `compute`/CAS |
| `@Volatile` | Cheapest | Visibility only, never atomicity; the survey records it and never counts it as confinement |
| Move every access onto one dispatcher | No shared state at all | Puts the IO pipeline's aftermath on the UI thread, and needs `withContext(Main)` in a process that outlives the screen ([ADR-0174](0174-a-run-in-flight-is-handed-to-a-retained-holder-when-its-screen-dies.md)) |

## Decision

Three mechanisms, one per invariant shape:

- **A monitor per collaborator** where the invariant spans more than one field or where order is
  behaviour: `synchronized(tracked)` in `KernelSessionRegistry`, `synchronized(byCell)` in
  `NotebookBreakpoints`, and one `state = Any()` per collaborator in `BaseSpaceKernelDebugger` and
  `IssuedSessions` (the gateway's issued-session bookkeeping). Every access of the fields it guards
  is inside the block, and a suspension — a flow `emit`, `registry.endAll`, the underlying
  debugger's own call, `sharedSockets.get()` — is never held under it. The survey reads `LOCKED`.
- **An `AtomicReference`/`AtomicBoolean`** where one reference moves at a time, its compound updates
  written as `getAndSet`/`compareAndSet`/`updateAndGet`: the single-reference fields. The survey
  reads `CONFINED`.
- **A `ConcurrentHashMap`** where the critical section spans a suspension: `CellDumpCache`, whose
  per-session and per-code fetches are socket round trips. `putIfAbsent` keeps the class's own
  contract — a duplicate round trip is harmless — while a plain map's lost entry is not. The survey
  reads `CONFINED`.

The survey's verdict is the produced proof for every site: one that still reads `UNCONFINED` or
`INHERITED_UNRESOLVED` after the change means an access was missed, not that the fix is done.

## Consequences

- A lost-update test is possible where the container's write is observable (the registry, the
  breakpoints store, the debugger's attached set, the dump cache) and is the red-first proof there.
  Where the harm is a missing happens-before, or the mutex pacing hides the lost update, the
  survey's re-run is the proof and the commit says which sites it covers.
- A new collaborator that shares state across contexts picks its shape from the table above rather
  than inventing a fourth.
- A monitor held across a suspension is a defect, not a style choice; so is a field guarded on some
  access paths and not others.
