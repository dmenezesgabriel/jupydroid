# OPS-029 — CI's Gradle plugin resolution stops failing intermittently

Milestone: `M14` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A tag build, a release build and a pull-request build resolve the Gradle plugins they need on their
first attempt, including the ones a cold `GRADLE_USER_HOME` needs, instead of dying 10–27 s into
configuration with `Plugin [id: 'org.jetbrains.kotlin.jvm', version: '2.4.21'] was not found … could
not resolve plugin artifact` and costing a human re-run.

## Demo

An OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)): nothing
on screen changes, so the demo is a run anyone can repeat.

1. `uv run --locked python scripts/check_gradle_repository_retry.py` — the replayed refusal: four
   Gradle invocations against a local repository that answers `429`, one per resolution shape CI
   failed in, printing one line per scenario and what the repository was asked. It exits 0 only when
   the shipped budget carries a refusal Gradle's default does not; it exits 1 on the tree as it stood
   before the fix.
2. `gh run list --workflow=ci.yml --limit 3` — the pull request's `gradle-gate` job runs the same
   replay as a step and is `success` on the first attempt.
3. The cold-resolution probe, which is the release path's shape (`release.yml`'s `apk` job runs with
   `cache-disabled: true`): `.github/workflows/diagnose-gradle-resolution.yml` dispatched on a probe
   branch resolves every plugin from an empty `GRADLE_USER_HOME` and prints the HTTP status each
   repository answered. Its two dispatches' logs are quoted in the commit body.

## Who else implements this

Not an app capability: no reference product carries this repository's CI. The authority is Gradle
itself, and the row that matters is the class whose behaviour the fix depends on.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | — | no CI plugin-resolution policy of this shape |
| `vscode@3f3380c668d0` | ABSENT | — | same |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | same |
| `intellij-community@406a27a8da07` | PARTIAL | `build.gradle.kts`, `settings.gradle.kts` | repositories declared, no behaviour under a refused one |
| `termux-app@3df69d1da197` | ABSENT | — | same |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | ABSENT | — | the runtime resolves no Gradle plugin |
| `gradle/gradle` 9.6.1 (the wrapper's own) | FULL | `ErrorHandlingModuleComponentRepository`, `NetworkingIssueVerifier` | `408`, `429` and a `5xx` are transient; three tentatives at a 1 s initial backoff, doubling (attempts at 0/1/3 s), then the repository is **disabled** for the build and the resolve fails. `UrlArtifactRepository.allowInsecureContinueWhenDisabled` does not fall through to a peer: it skips the immediate disabled short-circuit so the same repository is asked again (measured; see below) |
| `SpineEventEngine/config` PR #848 (2026-11-27) | FULL | `.github/workflows/publishing.yml` | the same class, one month earlier: Maven Central answered `429` to a `cache-disabled: true` invocation; the fix raises `org.gradle.internal.repository.max.tentatives` to 5 and `initial.backoff` to 5000 |

**Count:** 2 of 9, and both are Gradle-side rather than app-side. The mechanism is Gradle's; the
choice is how much of it this repository turns on.

## Implementation inventory

| Concern | Files |
|---|---|
| Where the decision is | `gradle.properties` — `systemProp.org.gradle.internal.repository.max.tentatives`, `……initial.backoff` |
| Refusal replayed as a test | `scripts/check_gradle_repository_retry.py` (new), `scripts/refusing_gradle_repository.py` and their test modules |
| CI witness | `.github/workflows/ci.yml` — a step in the `gradle-gate` job |
| Durable record | `docs/adr/0230-*.md` (new), `docs/backlog.md` row, this PRD (deleted on ship) |

## The evidence the fix rests on

Read from the runs themselves with `gh api repos/…/actions/runs/<id>/attempts/<n>/logs`:

| Run | Attempt | Failure |
|---|---|---|
| release PR #148 `48519272916` | 1 | `org.jetbrains.kotlin.jvm` marker, `BUILD FAILED in 10s` |
| PR #149 `48677249685` | 1 | the same marker, `BUILD FAILED in 10s` |
| PR #149 `48677249685` | 2 | green, two minutes later, **the same restored cache keys** |
| release `48681895037` `apk` | 1 and 2 | `org.gradle.toolchains.foojay-resolver-convention`, failed at 27 s and 22 s |
| release `48681895037` `apk` | 3 | green at 4m50s |
| CI `48835297266` (PR) `gradle-gate` | 1 | `Could not GET '…/kotlin-gradle-plugins-bom-2.4.21.pom'. Received status code 429 from server: Too Many Requests`, `BUILD FAILED in 17s` |

- The last one carries the status the earlier logs did not: the classpath resolution was **throttled**,
  not missing an artifact. It is also the shape the replay reproduces as the classpath scenario.

- The cache is not the variable: PR #149's two attempts restored the identical
  `gradle-home-v2|…-dada57a` and `gradle-dependencies-v2-2c910926…` entries.
- The artifact is not missing: both markers answer `200` today, and
  `gradle/verification-metadata.xml` holds Maven Central's POM sha256 for the Kotlin marker with the
  Plugin Portal's variant as `also-trust` — the two POMs differ in bytes, which is why the recorded
  pair exists.
- Egress was not down: the same job had downloaded PyPI packages 20 s earlier.
- So a registry refused the request for longer than Gradle's ~3 s budget, Gradle disabled it, and
  the plugin resolver reported a disabled repository as "not found".

## What the replay has measured

`scripts/check_gradle_repository_retry.py` runs four Gradle invocations — both resolution shapes CI
failed in, once at the shipped budget and once at Gradle's default as a control — against a local
repository that answers `429` for a 2 s window. It counts the requests that repository received,
which is what separates a budget that reached the daemon from one that did not: the build's own
message says only `not found` or `Could not resolve`.

- **Before the fix** (`gradle.properties` carrying no budget, so Gradle's 3): both required scenarios
  asked the repository **3 times** — 0.00 s / 0.21 s / 0.61 s — and failed inside the window, with
  `Plugin [id: 'com.example.probe-plugin-marker-…'] was not found` in the marker shape and
  `Could not resolve all artifacts for configuration 'classpath'` in the classpath shape. That is the
  CI failure reproduced, message for message.
- **With `5 / 5000` in `gradle.properties`**: the marker's attempts are 0.00 / 0.23 / 0.64 / 1.44 /
  **3.05 s** and the classpath's 0.00 / 0.20 / 0.61 / 1.41 / **3.02 s**, so the fifth leaves after the
  window and both shapes build green (24 s and 7 s); the controls stay at 3 attempts and stay red.
  Five attempts where the default made three is the proof the `systemProp.` line reaches the
  repository, not merely the build.
- **`allowInsecureContinueWhenDisabled.set(true)`** on `mavenCentral` and on the portal was measured
  and reverted: with the flag and the wider budget, the "the peer serves it" scenario still failed
  after its five attempts. Gradle 9.6.1's `checkToHandleDisabledRepository` skips the immediate
  disabled short-circuit and asks the *same* repository again; it never falls through to the next
  one. A setting the replay cannot witness is not shipped.

Two defects in the harness surfaced while measuring and are fixed: the repository answered only GET,
while Gradle HEADs a POM it has cached and read the `501` as a permanent failure; and a probe
coordinate reused across runs could be answered from the dependency cache, so a green build now counts
as met only when the repository was asked more often than Gradle's default.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Retry budget | Gradle's 3 tentatives / 1 s (~3 s); 5 / 5000 (~75 s) as `systemProp` in `gradle.properties`; the same as `-D` in each workflow | a longer budget delays a genuine outage by 72 s; as `-D` it is two places to forget and a new workflow silently loses it | `gradle.properties` — one home for local builds, the commit gate, CI and the autopilot loop, and the replay proves the `systemProp` path actually reaches the daemon (five attempts, where the default makes three) |
| A refused repository | default (the resolve fails); `allowInsecureContinueWhenDisabled = true` on the peers | measured on 9.6.1: the flag does **not** fall through to the peer — `checkToHandleDisabledRepository` skips the immediate short-circuit and asks the same repository again — and with it set the failover scenario still failed | not shipped: a setting the replay cannot witness is a configuration change that only looks like a fix. The budget already carries the refusal the CI runs hit |
| Cache for tags and PRs | `cache-read-only` as it is; enable the cache in `release.yml`'s `apk` job | the release job's `cache-disabled: true` is deliberate ("a release is built from what the lockfiles name, not from bytes another workflow could have left") and the failing runs had a warm PR cache anyway | leave both alone — a cache is not what was missing |
| The witness | cite Gradle's documentation; a replay of the refusal; a workflow-level retry loop | a retry around the whole gate would retry checks and hide a real detekt or test failure | a replay of the refusal, run as a CI step: it fails on the pre-fix tree and cannot retry a check |

## Deviations

- The replay overrides `initial.backoff` to 200 ms so the step stays ~20 s; the *count* is what each
  scenario measures and the shipped 5000 is asserted against `gradle.properties` by the test suite. A
  wall-clock replay at the shipped spacing would wait 75 s to prove the same thing.
- The classpath shape resolves through a `buildscript { }` block rather than
  `dependencyResolutionManagement`: that is the block today's CI failure resolved from, and the
  repositories `dependencyResolutionManagement` declares are read by the same retry class.
- The plugin portal and Maven Central are not contacted by the replay: the mechanism is the retry
  budget, which is one class for every transport, and a replay over the network would measure the
  day's throttling rather than the tree. The cold-resolution probe workflow covers the network side.
- Each run's probe coordinate carries a token, so the dependency cache never answers a scenario. A
  success counts as met only when the repository was asked more often than Gradle's default.

## Open decisions

None — the retry budget's home (`gradle.properties`) and its size (5 tentatives, 5 s) were settled
before the PRD was written, and the flag the first draft proposed is recorded above as measured and
reverted. The ADR records both.

## Surface

| Layer | Files |
|---|---|
| build properties | `gradle.properties` |
| check + tests | `scripts/check_gradle_repository_retry.py`, `scripts/refusing_gradle_repository.py` and their test modules |
| CI | `.github/workflows/ci.yml` (`gradle-gate` step) |
| CI probe | `.github/workflows/diagnose-gradle-resolution.yml` |
| durable record | `docs/adr/0230-*.md`, `docs/backlog.md`, this PRD (deleted on ship) |

No `domain`, `data`, `ui` or `di` change: this item ships no port and no app code.

## Tasks

- [x] T1 — this PRD.
- [x] T2 — `scripts/refusing_gradle_repository.py` (the repository that refuses and the fixture build it
  serves) and `scripts/check_gradle_repository_retry.py` with both test modules; red against the
  shipped tree, both required scenarios UNMET.
- [ ] T3 — the fix: the two `systemProp.` lines in `gradle.properties`; the flag measured and reverted;
  the replay green in both shapes; `ADR-0230`; the CI witness step and the cold-resolution probe.
- [ ] T4 — the PRD deleted, the backlog row set to `shipped`, and the closing runs named in the commit
  body.

## Out of scope

- A mirror repository (Google's Central mirror or an internal proxy): a fourth trust source for a
  class the retry budget already covers, and it still serves no copies of the Plugin Portal's own
  artifacts.
- Whether the Plugin Portal or Maven Central was the one refusing on each of those runs: the logs do
  not carry the status, and the probe branch measures what a runner sees today rather than what it
  saw then.
