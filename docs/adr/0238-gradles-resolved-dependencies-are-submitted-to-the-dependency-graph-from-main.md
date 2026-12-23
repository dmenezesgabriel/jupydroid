# ADR-0238 — Gradle's resolved dependencies are submitted to the dependency graph from `main`

Status: accepted
Date: 2026-12-23

## Context

GitHub builds the dependency graph from manifests it parses. For this repository that finds the `uv`,
`npm` and Actions dependencies and nothing from Gradle: `gradle.lockfile`, `buildscript-gradle.lockfile`
and `gradle/libs.versions.toml` are not manifests it reads. Measured on 2026-12-23 against `main` at
`115f274`:

```sh
gh api repos/dmenezesgabriel/jupydroid/dependency-graph/sbom \
  --jq '[.sbom.packages[].externalRefs[]?.referenceLocator|select(startswith("pkg:maven"))]|length'
# 0
```

So an advisory on `okhttp` or `bcprov-jdk18on` reaches neither Dependabot alerts nor a
dependency-review check, while [ADR-0137](0137-dependabot-updates-actions-and-uv-and-only-secures-gradle.md)
leans on Dependabot's security updates being the signal for Gradle. The graph has a Dependency
Submission API for a build that resolves its own dependencies, and `gradle/actions/dependency-submission`
calls it from the resolved graph of every project.

The submitting token needs `contents: write`, the only write scope a job here would hold outside
`release.yml`, so where the job lives and what it may read matters.

## Decision drivers

- A write token belongs to as little code as possible: no pull request, no `run:` script, no cache
  another workflow could have written.
- The graph is read from the default branch, so one snapshot per push to `main` is what is wanted.
- The Gradle setup stays what every other job uses (`temurin` 25, the action pinned by SHA).

## Options considered

| Option | Pro | Con |
|---|---|---|
| A job in `ci.yml` or `security.yml` | no new file | puts `contents: write` in the two files whose every job is `contents: read`, and `ci.yml` runs on pull requests |
| A new `dependency-graph.yml` | the write scope is in a file of one job, triggered by `push: main` and by hand | one more workflow file |
| `generate-and-upload` plus a `download-and-submit` job | keeps the write token off the Gradle run | a second job and an artifact for a run no pull request can reach; the trigger is already trusted |
| A Dependabot `gradle` ecosystem alone | no workflow | does not feed the dependency graph or dependency-review, and its version updates are off ([ADR-0137](0137-dependabot-updates-actions-and-uv-and-only-secures-gradle.md)) |

## Decision

`.github/workflows/dependency-graph.yml` runs `gradle/actions/dependency-submission` on a push to `main`
and by hand, with `permissions: {}` on the workflow and `contents: write` on its one job.

The action is pinned to the commit `setup-gradle` is already pinned to (`8da46b5`, v6.4.1), so the two
Gradle actions start at one release. The job reads no cache (`cache-disabled: true`, as
`release.yml` does) and uploads no artifact (`dependency-graph: generate-and-submit`). `checkout` keeps no
credentials, there is no `run:` step, and `scripts/dependency_graph_workflow_test.py` holds each of those.

The build root is the repository root (`settings.gradle.kts` is there), so no `build-root-directory`. No
Android SDK step is added: `ci.yml`'s `gradle-gate` configures the same projects on the same
`ubuntu-24.04` image with no SDK step either.

## Consequences

The repository's SBOM and Dependabot alerts see the Maven packages once the first run on `main` succeeds;
that is the check that closes this decision, and its count replaces the `0` above.

A pull request's dependency-review still sees no Gradle change. It compares snapshots of the pull
request's base and head, and this job submits only from `main`, never from a pull request's head. What
this decision gains is Dependabot alerts on `main`. Submitting on `pull_request` too would put a write
token in a run a pull request triggers; that is a separate decision, not taken here.

The job resolves every configuration in a cold Gradle home, under the strict lockfiles and
`gradle/verification-metadata.xml` ([ADR-0123](0123-dependencies-are-locked-strict-and-verified-by-sha256.md)).
If a configuration resolves differently there, the job fails on `main` without blocking a merge; the fix
is in the Gradle build, not in the job. A cold home is slower than `gradle-gate`'s cached one, which is the
price of reading no cache with a write token.

A reader may want to fold the `setup-java` and `setup-gradle` steps of every workflow into one local
composite action. Measured on this tree, there are five `setup-java` blocks (4 lines each) and four
`setup-gradle` blocks (3 lines each), 32 lines in all, and they differ where it counts: `ci.yml` and
`security.yml` read the cache and write it from `main`, `release.yml` disables it, one `security.yml`
step is conditional, and `diagnose-gradle-resolution.yml` runs no `setup-gradle` on purpose. A composite
would take `cache-read-only` and `cache-disabled` as inputs, cost about 30 lines and a Dependabot
directory entry to save about 16, and hide `cache-disabled: true` from `release.yml`, where
`scripts/release_publish_workflow_test.py` reads it. It is not done.
