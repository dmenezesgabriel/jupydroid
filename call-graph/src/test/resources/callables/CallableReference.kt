// A callable reference names a declaration exactly as a call does, so the walk crosses it.

fun entry() {
  consume(::middle)
}

fun consume(block: () -> Unit) = block()

fun middle() = leaf()

fun leaf() {}
