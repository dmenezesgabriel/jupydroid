# OPS-030 — Two unit tests stop failing at random in CI

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

`StdioLanguageServerTest.aPushedPublishDiagnostics_arrivesOnThePortStream` and
`JupydroidEnvSyncTest.sync_removesAWrapperWhoseScriptIsGone` pass on every run. Each one's race is
fixed where it starts. Nothing adds a retry or lengthens a timeout.

## Demo

This is an OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)).
Nothing changes on screen.

1. A regression test pins each race deterministically, and each one is red on the tree before the fix:
   - `JsonRpcChannelTest`: a notification sent before any collector starts;
   - `JupydroidEnvSyncTest`: a script removed within the same timestamp tick.
2. The two tests and the regressions pass 20 times in a row in one `devjob` job.
3. The pull request's `gradle-gate` passes.

## Scope

- `JsonRpcChannel`, so notifications reach a collector that starts after them.
- The `jupydroid-env.sh` staleness check, so it no longer trusts directory mtimes alone.
