// The confinement predicate: which context an access runs in — a lock, one dispatcher, several —
// and what a verdict reads from it. One class per verdict scenario; every access is pinned.

import com.jupydroid.example.title

object Dispatchers {
  val IO = "io"
  val Main = "main"
}

class Mutex {
  fun <T> withLock(block: () -> T): T = block()
}

class Scope(val dispatcher: Any?) {
  fun launch(dispatcher: Any? = null, block: () -> Unit) = block()
}

fun <T> withContext(dispatcher: Any?, block: () -> T): T = block()

fun thread(block: () -> Unit) = block()

fun synchronized(lock: Any, block: () -> Unit) = block()

annotation class Composable

val applicationScope = Scope(Dispatchers.IO)
val viewModelScope = Scope(Dispatchers.Main)

class LockedCounter {
  private val mutex = Mutex()
  var count = 0

  fun bump() = mutex.withLock { count += 1 }

  fun show() = mutex.withLock { println(count) }
}

class IoCache {
  val items = mutableListOf<Int>()

  suspend fun scan() = withContext(Dispatchers.IO) { items.add(1) }
}

class Defaulted(private val ioDispatcher: Any = Dispatchers.IO) {
  val stamps = mutableListOf<Long>()

  suspend fun stamp() = withContext(ioDispatcher) { stamps.add(1) }
}

class Scoped {
  var open = 0

  fun run() {
    applicationScope.launch { open += 1 }
  }
}

class ViewScoped {
  var loaded = false

  fun load() {
    viewModelScope.launch { loaded = true }
  }
}

class PipedFrames {
  var frames = 0

  fun start() {
    thread { frames += 1 }
  }

  @Composable
  fun show() {
    println(frames)
  }
}

var hits = 0

fun bump() {
  hits += 1
}

class Pane {
  @Composable
  fun tap() {
    bump()
  }
}

class Worker {
  fun go() {
    applicationScope.launch { bump() }
  }
}

class Tickable : Comparable<Tickable> {
  var ticks = 0

  override fun compareTo(other: Tickable): Int {
    ticks += 1
    return ticks
  }
}

class Agent : BackupAgent {
  var writes = 0

  override fun onBackup() {
    writes += 1
  }
}

class Synced {
  private val gate = Any()
  var total = 0

  fun add() = synchronized(gate) { total += 1 }

  fun sum() = synchronized(gate) { println(total) }
}

class SplitWrites {
  private val first = Mutex()
  private val second = Mutex()
  var a = 0

  fun up() = first.withLock { a += 1 }

  fun down() = second.withLock { a += 1 }
}

class Orphan {
  var stray = 0

  fun touch() {
    stray += 1
  }
}

class SharedScreen : Comparable<SharedScreen> {
  var title = ""

  override fun compareTo(other: SharedScreen): Int = title.length

  @Composable
  fun draw() {
    println(title)
  }
}

class TwoThreads {
  var ticks2 = 0

  fun start() {
    thread { ticks2 += 1 }
  }

  fun stop() {
    thread { ticks2 += 1 }
  }
}

class OneThread {
  var seen = 0

  fun run() {
    thread {
      seen += 1
      println(seen)
    }
  }
}

class Mixed {
  var partial = 0

  fun known() {
    viewModelScope.launch { partial += 1 }
  }

  fun unknown() {
    partial += 1
  }
}

// A site used as its own monitor — the lock acquisition is not an access of what it names.
class SelfGuarded {
  private val entries = mutableMapOf<String, Int>()

  fun put(key: String, value: Int) = synchronized(entries) { entries[key] = value }

  fun value(key: String) = synchronized(entries) { entries[key] }
}

// A method annotated @Synchronized holds its receiver's monitor for its whole body, and a helper
// it calls runs under that monitor too — the access inside the helper is locked by it.
class SynchronizedFold {
  private var held = 0
  private val notes = mutableListOf<Int>()

  @Synchronized
  fun opened(value: Int) {
    held = value
    send()
  }

  @Synchronized
  fun changed(value: Int) {
    held = value
    send()
  }

  private fun send() {
    println(held)
    notes.add(held)
  }

  @Composable
  fun show() {
    opened(1)
  }
}

// A lock is held only where its body runs: a lambda the runtime invokes later does not inherit
// the monitor of the call that created it.
class LaunchedUnderLock {
  private val gate = Any()
  private var leaked = 0

  fun start() = synchronized(gate) {
    applicationScope.launch { leaked += 1 }
  }

  fun show() = synchronized(gate) {
    println(leaked)
  }

  @Composable
  fun draw() {
    show()
    start()
  }
}
