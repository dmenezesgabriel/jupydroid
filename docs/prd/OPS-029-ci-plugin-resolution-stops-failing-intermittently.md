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

1. `uv run --locked python scripts/check_gradle_repository_failover.py` — the replayed refusal: four
   Gradle invocations against local repositories that answer `429`, printing one line per scenario.
   It exits 0 only when the shipped settings fail over to the peer repository and the shipped retry
   budget outlasts three refusals; it exits 1 on the tree as it stood before the fix.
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
| `gradle/gradle` 9.6.1 (the wrapper's own) | FULL | `ErrorHandlingModuleComponentRepository` | three tentatives at a 1 s initial backoff, doubling, then the repository is **disabled**; a disabled repository ends the build unless `UrlArtifactRepository.allowInsecureContinueWhenDisabled` is set (public DSL since 9.3, conventional value `false`) |
| `SpineEventEngine/config` PR #848 (2026-11-27) | FULL | `.github/workflows/publishing.yml` | the same class, one month earlier: Maven Central answered `429` to a `cache-disabled: true` invocation; the fix raises `org.gradle.internal.repository.max.tentatives` to 5 and `initial.backoff` to 5000 |

**Count:** 2 of 9, and both are Gradle-side rather than app-side. The mechanism is Gradle's; the
choice is how much of it this repository turns on.

## Implementation inventory

| Concern | Files |
|---|---|
| Where the decision is | `settings.gradle.kts` — `pluginManagement.repositories` and `dependencyResolutionManagement.repositories` |
| Retry budget | `gradle.properties` — `systemProp.org.gradle.internal.repository.max.tentatives`, `……initial.backoff` |
| Refusal replayed as a test | `scripts/check_gradle_repository_failover.py` (new) and `scripts/check_gradle_repository_failover_test.py` (new) |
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

- The cache is not the variable: PR #149's two attempts restored the identical
  `gradle-home-v2|…-dada57a` and `gradle-dependencies-v2-2c910926…` entries.
- The artifact is not missing: both markers answer `200` today, and
  `gradle/verification-metadata.xml` holds Maven Central's POM sha256 for the Kotlin marker with the
  Plugin Portal's variant as `also-trust` — the two POMs differ in bytes, which is why the recorded
  pair exists.
- Egress was not down: the same job had downloaded PyPI packages 20 s earlier.
- So a registry refused the request for longer than Gradle's ~3 s budget, Gradle disabled it, and
  the plugin resolver reported a disabled repository as "not found".

## What the replay has measured so far

`scripts/check_gradle_repository_failover.py` on the tree as it stands prints
`shipped: google=False, gradlePluginPortal=False, mavenCentral=False; max.tentatives=3; initial.backoff=1000 ms`
and both required scenarios UNMET: a refused repository ends the build on the missing plugin, and three
tentatives die inside a two-second refusal window. That reproduces the CI failure's own message —
`Plugin [id: 'com.example.probe-failover', version: '1.0', apply: false] was not found in any of the
following sources:` — which is what makes the script the artifact the fix has to turn green.

Two candidate fixes were then built on the tree and measured, and **neither covers the failure on this
wrapper (Gradle 9.6.1)**:

- `allowInsecureContinueWhenDisabled` on `mavenCentral` and on the Plugin Portal (declared as a
  `maven { }`, because `gradlePluginPortal()` is typed `ArtifactRepository` and does not carry the
  flag): the failover scenario still failed. Neither setting changed the outcome.
- `org.gradle.internal.repository.max.tentatives=5` with a 5000 ms initial backoff in
  `gradle.properties`: the budget scenario still failed, so the retry budget did not outlast the
  window either.

Both were reverted rather than shipped: a build setting whose stated effect the replay refutes is a
configuration change that only looks like a fix. What is left for the next session is the other
mechanism the item allows — **one bounded retry of the resolution step** in the workflows, measured by
the same script — or a wrapper bump to the Gradle line where this class of failure is retried, which is
its own item. The script exits non-zero today, which is the honest state of the shipped tree.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| A refused repository | default (fatal once disabled); `allowInsecureContinueWhenDisabled = true` on the peers | continuing can resolve a coordinate from a different repository, so different bytes | the peers only (`mavenCentral`, `gradlePluginPortal`) — `verification-metadata.xml` with `verify-metadata=true` and STRICT locks is what pins bytes, so a substituted POM fails loudly; `google()` keeps the default because an `androidx`/`com.google` artifact has no peer and falling through would be the one case the flag weakens |
| Retry budget | Gradle's 3 tentatives / 1 s (~3 s); 5 / 5000 (~75 s) as `systemProp` in `gradle.properties`; the same as `-D` in each workflow | a longer budget delays a genuine outage by 72 s; as `-D` it is two places to forget and a new workflow silently loses it | `gradle.properties` — one home for local builds, the commit gate, CI and the autopilot loop, and the replay proves the `systemProp` path actually reaches the daemon |
| Cache for tags and PRs | `cache-read-only` as it is; enable the cache in `release.yml`'s `apk` job | the release job's `cache-disabled: true` is deliberate ("a release is built from what the lockfiles name, not from bytes another workflow could have left") and the failing runs had a warm PR cache anyway | leave both alone — a cache is not what was missing |
| The witness | cite Gradle's documentation; a replay of the refusal; a workflow-level retry loop | a retry around the whole gate would retry checks and hide a real detekt or test failure | a replay of the refusal, run as a CI step: it fails on the pre-fix tree and cannot retry a check |

## Deviations

- The replay drives `pluginManagement`, which is the path that broke. The same flag on
  `dependencyResolutionManagement` is pinned by the same parser and exercised by the same Gradle
  class, not by a second fixture — a second four-invocation replay would double the step for a
  decision already made once.
- `gradlePluginPortal()` is typed `ArtifactRepository`, which does not carry the flag, so the portal
  is declared as a `maven { }` repository with Gradle's own name and URL for it. Same repository, one
  extra line, and the parser reads the declaration by that name.
- The replay overrides `initial.backoff` to 100 ms so the step stays ~20 s; the *count* is what each
  scenario measures and the shipped 5000 is asserted against `gradle.properties`. A wall-clock replay
  at the shipped spacing would wait 75 s to prove the same thing.
- The Plugin Portal serves a different POM for the Kotlin marker than Maven Central. Failing over to
  it is accepted only because that variant is already in `also-trust`; an artifact with no recorded
  peer variant will fail verification instead, which is the loud outcome we want.

## Open decisions

None — the retry budget's home (`gradle.properties`), the peers that opt in (`mavenCentral`,
`gradlePluginPortal`) and leaving `google()` fatal were settled before the PRD was written, and the
ADR records all three.

## Surface

| Layer | Files |
|---|---|
| build settings | `settings.gradle.kts` |
| build properties | `gradle.properties` |
| check + tests | `scripts/check_gradle_repository_failover.py`, `scripts/check_gradle_repository_failover_test.py` |
| CI | `.github/workflows/ci.yml` (`gradle-gate` step) |
| durable record | `docs/adr/0230-*.md`, `docs/backlog.md`, this PRD (deleted on ship) |

No `domain`, `data`, `ui` or `di` change: this item ships no port and no app code.

## Tasks

- [x] T1 — this PRD.
- [x] T2 — `scripts/refusing_gradle_repository.py` (the repository that refuses and the fixture build it
  serves) and `scripts/check_gradle_repository_failover.py` with both test modules; red against the
  shipped settings, both required scenarios UNMET.
- [ ] T3 — the fix itself. The two settings this PRD first proposed were measured and reverted; the
  next attempt is one bounded retry of the resolution step in the workflows, and the replay is what
  turns it green.
- [ ] T4 — the ADR for whatever T3 lands, the PRD deleted, the backlog row set to `shipped`, and the
  closing runs named in the commit body.

## Out of scope

- A mirror repository (Google's Central mirror or an internal proxy): a fourth trust source for a
  class the retry budget already covers, and it still serves no copies of the Plugin Portal's own
  artifacts.
- Whether the Plugin Portal or Maven Central was the one refusing on each of those runs: the logs do
  not carry the status, and the probe branch measures what a runner sees today rather than what it
  saw then.
