# ADR-0230 — A refused repository is retried on Gradle's own budget, not around it

Status: accepted
Date: 2026-12-11

## Context

CI's `gradle-gate` lost five runs in two days, all in configuration, 10–27 s in, before any task:
`Plugin [id: 'org.jetbrains.kotlin.jvm', version: '2.4.21'] was not found … could not resolve plugin
artifact` (run `48519272916`, run `48677249685`, `BUILD FAILED in 10s`),
`org.gradle.toolchains.foojay-resolver-convention` twice in `48681895037`'s `apk` job, and — carrying
the fact the others did not — run `48835297266`:

```
> Could not GET '…/org/jetbrains/kotlin/kotlin-gradle-plugins-bom/2.4.21/…pom'.
  Received status code 429 from server: Too Many Requests
BUILD FAILED in 17s
```

The caches were not the variable (a failing attempt and its green retry two minutes later restored
the same keys), the artifacts were never missing (both markers answer `200`), and egress was up (the
same job had fetched PyPI packages 20 s earlier). A shared runner was **throttled**, and the build
died 17 s in.

What Gradle 9.6.1 — the wrapper's own — does about that, read from the shipped distribution rather
than from documentation:

- `NetworkingIssueVerifier.isLikelyTransientNetworkingIssue` classifies `408`, `429` and any `5xx` as
  transient; only an authentication status is permanent.
- `ErrorHandlingModuleComponentRepository$…Access.performOperationWithRetries` reads
  `org.gradle.internal.repository.max.tentatives` (default 3) and
  `org.gradle.internal.repository.initial.backoff` (default 1000 ms), sleeps the backoff and doubles
  it, and once the budget is spent disables that repository for the rest of the build and fails the
  resolve. The default's attempts leave at 0 s, 1 s and 3 s.
- `DefaultSystemPropertiesInstaller.setSystemPropertiesFromGradleProperties` applies every
  `systemProp.*` line with `System.setProperty` at the start of **every** build — a reused daemon
  included — before settings are evaluated, so every repository instance sees it.

So the mechanism is the platform's own and the only question is how wide to set it.

## Decision drivers

- The cause is a throttle window of seconds (17 s, observed), not a missing artifact, a cold cache or
  a broken coordinate.
- One home, covering the commit gate, the autopilot loop, a developer's build, CI, and the release job
  that deliberately runs with `cache-disabled: true`.
- No check may be retried: detekt, lint and the test suites run once, so a retry wrapped around the
  gate is not an option.
- Whatever ships has to be measured on this host, not cited.

## Options considered

| Option | Pro | Con | Verdict |
|---|---|---|---|
| Gradle's budget raised in `gradle.properties` (5 tentatives, 5 s) | native; one home for every entry point; measured on this host | a genuine outage now costs 75 s before failing instead of 3 s | **chosen** |
| `allowInsecureContinueWhenDisabled = true` on the peers | the documented switch for a repository that was disabled | measured: it does **not** fall through to the peer. `checkToHandleDisabledRepository` skips the immediate disabled short-circuit and the *same* repository is asked again; with the flag and the wider budget even a never-ending refusal kept failing | not shipped — a setting the replay cannot witness is a configuration change that only looks like a fix |
| One bounded retry of a resolution step in each workflow | would carry a window longer than any budget | covers only the workflows someone edits, retries a whole step rather than a repository, and the measured window already fits the budget | not shipped |
| A cache that tag and PR builds can read | cheaper cold resolution | not the variable: the identical cache keys were restored on a failing and a passing attempt of the same PR | not shipped |
| A mirror (Google's, or an internal proxy) | removes the throttling source | a fourth trust source and a new byte provenance, for a class the budget already covers; it still serves no copies of the Plugin Portal's own artifacts | out of scope |
| A wrapper bump to a Gradle line that behaves differently | might remove the class | 9.6.1's budget already reaches 75 s; a bump rewrites the lockfiles and `verification-metadata.xml` and is its own item | no |

## Decision

`gradle.properties` states the budget:

```
systemProp.org.gradle.internal.repository.max.tentatives=7
systemProp.org.gradle.internal.repository.initial.backoff=5000
```

attempts at 0 s / 5 s / 15 s / 35 s / 75 s / 155 s / **315 s**. Five tentatives (75 s) were the first
answer, and a cold-resolution probe on a runner then showed why it was not enough: the first dispatch
resolved everything from an empty `GRADLE_USER_HOME` in 49 s, and the second — started eight seconds
earlier, so the two overlapped — was answered `429` for the same plugin marker five times, at
19:59:10, 19:59:15, 19:59:25, 19:59:45 and 20:00:25, and failed. Those five timestamps are one
budget's 5 s doubling, so the retry worked and the window outlived it.

What the wider budget carries is measured at the shipped spacing, not argued: the replay's fixture
held a refusal open for **100 s** — longer than five tentatives reach (75 s) — and the sixth attempt
at 155 s was served, the build completing in 3 m 19 s:

```
max.tentatives: 7 initial.backoff: 5000
attempts: 7 arrivals: (0.0, 5.0, 15.1, 35.1, 75.1, 155.1, 155.9)
exit: 0 | BUILD SUCCESSFUL in 3m 19s
```

Two probes dispatched on the branch that carries this budget (`48868659035`, `48868679040`) both
resolved cold, in 54 s and 1 m 2 s, with no refusal: they show the settings resolve on a runner,
while the fixture is what holds a window open on purpose.

The witness is a replay, run as a step of `gradle-gate` in `.github/workflows/ci.yml`:
`scripts/check_gradle_repository_retry.py` with `scripts/refusing_gradle_repository.py` starts a
local Maven repository that answers `429` for a 2 s window and a throw-away build that resolves one
probe from it, in the two shapes CI failed in — a plugin marker, and a build-script `classpath(…)`
dependency — each once at the shipped budget and once at Gradle's default. It counts the requests the
repository received, because the build's own message cannot tell a retry from a give-up, and it
withholds a verdict on a green build that asked no more often than the default, so a dependency cache
that answered everything cannot pass for a fix.

| Build | Plugin marker | Build-script classpath |
|---|---|---|
| shipped budget (7) | eight requests at 0.00/0.23/0.64/1.44/**3.05** s, then the marker, its POM and jar at 3.42/3.49/3.56 s — green in 24 s | six requests at 0.00/0.20/0.61/1.41/**3.02**/3.03 s — green in 7 s |
| Gradle's default (3) | three requests at 0.00/0.21/0.61 s, `was not found` | three requests at 0.00/0.20/0.61 s, `Could not resolve … 'classpath'` |

The hand-dispatched network-side probe that resolved every plugin from an empty `GRADLE_USER_HOME`
with `--info` was removed: the replay in `ci.yml`'s `gradle-gate` supersedes it, and the wider budget
in `gradle.properties` is read back by `scripts/check_gradle_repository_retry_test.py`.

## Consequences

- A genuine registry outage now fails ~5 min in per repository, not 3 s. That delay is the price of
  the window, and it lands on the same build that would otherwise have failed at 3 s. A registry window
  longer than 315 s still fails the build: the probe and the fixture measure it rather than the budget
  pretending otherwise, and a window that long is a registry incident, not a runner transient.
- The setting is invisible in a green build. `scripts/check_gradle_repository_retry_test.py` reads it
  back from `gradle.properties`, and the replay fails when the line is missing or too narrow, so a
  revert cannot arrive quietly.
- Nothing retries a check: the replay is its own step, it runs no gate task, and the gate still runs
  once.
- A repository refused past its budget is still disabled for the rest of that build. The flag that
  reads like the remedy for that does not do it on 9.6.1 and is not shipped.
- The replay's fixture answers `HEAD` (Gradle revalidates a cached POM with one, and a `501` reads as
  a permanent failure) and serves the plugin marker under the plugin id as its group; without either,
  the plugin scenario fails for a reason of the harness's own.
