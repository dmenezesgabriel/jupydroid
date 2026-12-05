package com.jupydroid.callgraph

/**
 * What makes a piece of state shared and mutable — the survey's site kinds. The predicate is
 * pinned as fixture Kotlin in `call-graph/src/test/resources/cases/MutableSites.kt`: a `var` is
 * state, a `val` naming a mutable container is state through the container, an immutable `val` is
 * not a site, and Compose's `mutableState*Of` is its own kind because the snapshot runtime is the
 * confinement, not a caller's lock.
 */
enum class MutableSiteKind {
  /** A `var` — member, object member, top-level or delegated to a non-Compose delegate. */
  VAR,

  /** A `MutableStateFlow` — confined by the flow's own serialisation. */
  STATE_FLOW,

  /** A `MutableSharedFlow`. */
  SHARED_FLOW,

  /** A `Channel`. */
  CHANNEL,

  /** An `Atomic*` — `AtomicBoolean`, `AtomicLong`, `AtomicReference`, … */
  ATOMIC,

  /** A mutable container — `mutableListOf`, `MutableMap`, `ArrayDeque`, … */
  COLLECTION,

  /** A thread-safe container by construction — `Concurrent*`, `CopyOnWrite*`. */
  CONCURRENT,

  /** Compose snapshot state — `mutableStateOf`, `mutableStateListOf`, … */
  COMPOSE_STATE,

  /** A local `var` that escapes into a lambda — shared only where that lambda runs. */
  CAPTURED_LOCAL,
  ;

  companion object {
    /**
     * The kind a declared-type or factory-call name denotes — `MutableStateFlow` is `STATE_FLOW`,
     * `mutableListOf` is `COLLECTION` — or `null` when the name is not a mutable container.
     */
    fun forContainerName(name: String): MutableSiteKind? = byName[name] ?: prefixed(name)

    private val byName =
      mapOf(
        "MutableStateFlow" to STATE_FLOW,
        "MutableSharedFlow" to SHARED_FLOW,
        "Channel" to CHANNEL,
        "MutableState" to COMPOSE_STATE,
        "SnapshotStateList" to COMPOSE_STATE,
        "SnapshotStateMap" to COMPOSE_STATE,
        "mutableStateOf" to COMPOSE_STATE,
        "mutableIntStateOf" to COMPOSE_STATE,
        "mutableLongStateOf" to COMPOSE_STATE,
        "mutableFloatStateOf" to COMPOSE_STATE,
        "mutableDoubleStateOf" to COMPOSE_STATE,
        "mutableStateListOf" to COMPOSE_STATE,
        "mutableStateMapOf" to COMPOSE_STATE,
        "MutableList" to COLLECTION,
        "MutableMap" to COLLECTION,
        "MutableSet" to COLLECTION,
        "MutableCollection" to COLLECTION,
        "ArrayDeque" to COLLECTION,
        "ArrayList" to COLLECTION,
        "HashMap" to COLLECTION,
        "HashSet" to COLLECTION,
        "LinkedHashMap" to COLLECTION,
        "LinkedHashSet" to COLLECTION,
        "mutableListOf" to COLLECTION,
        "mutableMapOf" to COLLECTION,
        "mutableSetOf" to COLLECTION,
        "arrayListOf" to COLLECTION,
        "hashMapOf" to COLLECTION,
      )

    private val byPrefix =
      listOf(
        "Atomic" to ATOMIC,
        "Concurrent" to CONCURRENT,
        "CopyOnWrite" to CONCURRENT,
      )

    private fun prefixed(name: String): MutableSiteKind? {
      val hit = byPrefix.firstOrNull { pair -> name.startsWith(pair.first) }
      return hit?.second
    }
  }
}

/**
 * One shared-mutable declaration in the tree: what kind it is, what to call it, where it is
 * written, and the evidence flags the confinement analysis reads — [captured] records that a
 * local escapes into a lambda, [volatile] that it carries `@Volatile` (visibility only, never
 * atomicity).
 */
data class MutableSite(
  val kind: MutableSiteKind,
  val name: String,
  val path: String,
  val line: Int,
  val captured: Boolean = false,
  val volatile: Boolean = false,
)
