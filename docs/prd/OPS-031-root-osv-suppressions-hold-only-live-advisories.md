# OPS-031 — The root osv-scanner suppressions hold only live advisories

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

`osv-scanner.toml` at the root suppresses only advisories that the scanner still reports. Each entry
carries a date it was checked, so an entry goes stale only when it expires and never hides a newer
advisory.

## Demo

This is an OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)).
Nothing changes on screen, so the demo is a run anyone can repeat.

1. `gh api /advisories/GHSA-c6wh-w8c3-cv3g` shows `glob` at `>= 14.0.0, < 14.0.6`.
   `package-lock.json` locks glob 7.2.3, so the scanner has nothing to match and the entry is deleted.
2. `gh api /advisories/GHSA-rr9w-vmjp-9cg9` shows `pillow` at `<= 13.0.0` with
   `first_patched_version: null`, and PyPI's latest Pillow is 13.0.0.
   There's no lock to move, so the entry is re-dated.
3. `gh workflow run security.yml --ref <branch>` passes its `security / osv-scanner` job,
   filters out exactly the two live entries (bleach in `tools/rootfs/`, Pillow at the root),
   and prints no unused-ignore notice.

## Scope

- In scope: the root `osv-scanner.toml`.
- Out of scope: `tools/rootfs/osv-scanner.toml`. Its bleach entry is still live.
