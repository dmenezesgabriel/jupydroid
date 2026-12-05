// A reference the front end cannot resolve is recorded as an opaque edge, never dropped.

fun entryUnresolved() {
  accept(::absentMiddle)
}

fun accept(block: () -> Unit) = block()
