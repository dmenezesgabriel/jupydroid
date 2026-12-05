// Loops belong to the node that owns them: `poll`'s loop counts on `poll`, and the loop inside the
// runtime-body lambda counts on the lambda's own node — never on `outer`.

annotation class Composable

@Composable
fun poll() {
  while (isActive()) {
    tick()
  }
}

@Composable
fun outer() {
  launch { while (isActive()) { tick() } }
}

fun launch(block: () -> Unit) = block()

fun isActive() = false

fun tick() {}
