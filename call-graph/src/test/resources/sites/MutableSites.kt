// The mutable-site predicate: one positive per kind, and the shapes each kind leaves alone.
// A `var` is state; a `val` naming a mutable container is state through the container; an
// immutable `val` is not a site. Compose's `mutableState*Of` is its own kind — the snapshot
// runtime is the confinement, not a caller's lock.

class MutableStateFlow<T>(var value: T)

class MutableSharedFlow<T>

class Channel<T>

class AtomicBoolean(var value: Boolean)

class AtomicLong(var value: Long)

class ConcurrentHashMap<K, V>

class MutableState<T>(var value: T)

class SnapshotList<T> : MutableList<T> by mutableListOf()

fun <T> mutableStateOf(value: T): MutableState<T> = MutableState(value)

fun <T> mutableStateListOf(): SnapshotList<T> = SnapshotList()

class Delegate {
  operator fun getValue(thisRef: Any?, property: Any?): Int = 0

  operator fun setValue(thisRef: Any?, property: Any?, value: Int) {}
}

fun launch(block: () -> Unit) = block()

var global = 0 // VAR: a top-level var is shared by every caller

object Shared {
  var refCount = 0 // VAR: an object member is shared by every caller
}

class WithParam(var sized: Int, val items: MutableList<Int>)

class Holder {
  var counter = 0 // VAR
  private var hidden = 0 // VAR: private still shares inside the class
  lateinit var late: String // VAR

  @Volatile var published = 0 // VAR carrying volatile evidence
  var backing = MutableStateFlow(0) // STATE_FLOW: the container names the kind, var or val
  val flow = MutableStateFlow(0) // STATE_FLOW
  val events = MutableSharedFlow<Int>() // SHARED_FLOW
  val inbox = Channel<Int>() // CHANNEL
  val open = AtomicBoolean(false) // ATOMIC
  val ticking = AtomicLong(0) // ATOMIC
  val items = mutableListOf<Int>() // COLLECTION
  val lookup: MutableMap<String, Int> = mutableMapOf() // COLLECTION by declared type
  val queue = ArrayDeque<Int>() // COLLECTION
  val index = ConcurrentHashMap<String, Int>() // CONCURRENT: thread-safe by construction
  var pane by mutableStateOf(0) // COMPOSE_STATE: the snapshot runtime confines it
  val names = mutableStateListOf<String>() // COMPOSE_STATE: a snapshot collection
  var watched by Delegate() // VAR: a non-Compose delegate stays VAR
  val fixed = listOf<Int>() // not a site: immutable container
  val answer = 42 // not a site
  val view = flow.value // not a site: immutable Int read
}

fun spawn() {
  var collected = 0
  launch { collected += 1 } // collected is CAPTURED_LOCAL: it escapes into a lambda

  var untouched = 0 // not a site: never leaves its function
  untouched += 1

  var inlineSum = 0
  listOf(1, 2).forEach { inlineSum += it } // CAPTURED_LOCAL: any lambda capture counts

  var readOnly = 0
  launch { println(readOnly) } // CAPTURED_LOCAL: a read inside a lambda still shares

  val localItems = mutableListOf<Int>()
  launch { localItems.add(1) } // captured too, and keeps its COLLECTION kind
}
