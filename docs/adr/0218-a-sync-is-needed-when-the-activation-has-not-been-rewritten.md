# ADR-0218 — A sync is needed when the activation has not been rewritten, and the helper answers it

Status: accepted
Date: 2026-12-09

## Context

ADR-0215 made `jupydroid-env sync` append a block to a project environment's own `bin/activate`,
so `source .venv/bin/activate` enters the wrapper mirror and names the environment once. Its
repair runs inside `sync`, before the freshness check
(`app/src/main/assets/space-tools/jupydroid-env.sh`, `sync_environment`).

The `cd` hook that activates a project decided *whether to call `sync`* from timestamps alone
(`app/src/main/assets/space-tools/project-env.sh`): a missing mirror, or a `bin` newer than it. An
environment made by an APK that predates ADR-0215 is in the opposite state — the old sync ran
*after* pip, so its mirror is the newest thing in it and its `activate` is still CPython's own.
Measured with the real hook and helper against a throwaway environment: marker absent before
the `cd` and after it, `ipython` still resolving to the raw `.venv/bin/ipython`, `PS1` still
doubled; only an explicit `jupydroid-env sync` repaired it. The user's reported environment
(`~/test-123`) is exactly that state, so updating the app left it broken until the person happened
to run a sync or a `pip`.

Timestamps cannot see this state: "current" and "made before the rewrite" look identical from the
mirror and `bin` alone. The marker that distinguishes them lives in the helper, which is also the
only writer of the block.

## Decision drivers

- The repair must reach an environment made before the update, on the first `cd`, with no explicit
  sync and no user action.
- A `cd` that stays in one project must not pay for a sync that changes nothing.
- One home for "is this environment current": the marker is written by the helper, so the helper
  answers whether it is there; a second copy of the marker string in the hook is the drift this
  project's rules forbid.
- The `cd` hook must keep working when the helper cannot answer: a mirror that is there still
  activates.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Call `jupydroid-env sync` on every entry, let `sync` decide | One home, no new verb | Its path check and rewrite cost several forks on every entry into a project, which the hook was built to avoid |
| Test the marker in the hook (`grep` of `activate`) | No new process beyond `grep` | The marker's text becomes a second home for one fact, in an asset the helper's author must remember to change |
| A stamp file the writer leaves, tested by the hook | Cheapest check: one `[ -f ]`, no process | New persisted state that can lie: a hand-edited `activate` with the stamp still there is never repaired again |
| A helper verb that answers the question | One home for the marker and for the freshness rule; the hook asks and nothing else | One short-lived process per entry into a project (none for a `cd` that stays) |

## Decision

`jupydroid-env` gains `needs-sync <environment>`, which exits `0` when a sync would change
something — the mirror absent or older than the environment's own `bin`, or `activate` not yet
carrying the rewrite — and `1` otherwise; the `cd` hook asks it instead of testing timestamps.

The verb and `sync` share the two rules (`mirror_is_stale`, `activation_is_rewritten`), so the
answer the hook acts on is the condition `sync` itself uses. The hook keeps its early return for
the environment it is already in, so only entering a project asks.

## Consequences

- An environment created by any earlier APK is repaired the first time it is entered after the
  update: `ipython` answers through the wrapper and the prompt names the environment once, with no
  explicit sync (`ProjectEnvHookTest.anEnvironmentMadeBeforeTheRewrite_isRepairedOnTheFirstEntry`,
  `JupydroidEnvSyncTest.needsSync_anEnvironmentWhoseActivationPredatesTheRewriteNeedsOne`).
- A project entry now costs one `jupydroid-env` invocation where it cost nothing; a `cd` inside the
  project still costs nothing. This is the price of one home for the rule, and it is the hook's
  only process on the common path.
- A marker that is present while the block is incomplete (a `cat >>` interrupted midway) reads as
  rewritten. Making the check content-complete would mean parsing shell; `sync` rewrites the whole
  block on the next run it is asked for, and the block is idempotent by its own guard.
- The hook still activates on a mirror that is there when the helper cannot answer (a missing or
  broken helper): only a *failed* `sync` leaves the shell unactivated, which is the behaviour
  `ProjectEnvHookTest.aFailedSync_activatesNothingAndTheNextCdRetries` pins.
