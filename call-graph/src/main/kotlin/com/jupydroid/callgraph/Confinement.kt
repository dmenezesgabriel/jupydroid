package com.jupydroid.callgraph

/** Which thread of execution a piece of code runs on — the survey's context vocabulary. */
enum class ContextKind {
  /** The Android main thread — composition, UI events, the common platform callbacks. */
  MAIN,

  /** A named coroutine dispatcher — `Dispatchers.IO`, `Dispatchers.Default`. */
  DISPATCHER,

  /** A raw thread or a non-main callback — `thread {}`, `post {}`, binder, the crashing thread. */
  THREAD,
}

/** One execution context: its kind and what named it (`Dispatchers.IO`, `viewModelScope`, `binder`). */
data class AccessContext(val kind: ContextKind, val detail: String)

/**
 * What confines one access path: the [dispatcher] it runs on — `null` when it inherits the
 * caller's — and the [locks] held along the path, so a path under `mutex.withLock` carries `mutex`.
 */
data class Confinement(val dispatcher: AccessContext?, val locks: Set<String>)

/** [inBody] evidence laid over an [inherited] path: the nearest dispatcher wins, locks accumulate. */
internal fun merge(inBody: Confinement, inherited: Confinement): Confinement =
  Confinement(inBody.dispatcher ?: inherited.dispatcher, inherited.locks + inBody.locks)

/**
 * The race survey's per-site verdict — open decision 5's classification, pinned by
 * `call-graph/src/test/resources/confinement/Confinement.kt`.
 */
enum class RaceVerdict {
  /** Confined by construction — flows, atomics, concurrent collections, Compose snapshot state. */
  CONFINED,

  /** Every access path shares at least one lock — the lock serializes the site. */
  LOCKED,

  /** Every access path runs on one context — `Dispatchers.IO` all the way down, or main only. */
  DISPATCHER_CONFINED,

  /** Two contexts reach the site with no common lock — the race findings. */
  UNCONFINED,

  /** The accesses' contexts could not be determined — reported, never guessed. */
  INHERITED_UNRESOLVED,
}

/** One site's survey row: the verdict, the confinement paths seen, and how many accesses were found. */
data class SiteVerdict(
  val site: MutableSite,
  val verdict: RaceVerdict,
  val paths: List<Confinement>,
  val accesses: Int,
)

/** The survey's result: a verdict per site plus the references the resolver could not resolve. */
data class SurveyResult(val verdicts: List<SiteVerdict>, val unresolved: List<UnresolvedReference>)
