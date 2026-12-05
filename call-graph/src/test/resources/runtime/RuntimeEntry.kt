// A runtime-invoker lambda inside a composable entry: the lambda's calls belong to the lambda's own
// walk, and must not be attributed to the enclosing function's path.

annotation class Composable

@Composable
fun outer() {
  launch { helper() }
}

fun launch(block: () -> Unit) = block()

fun helper() {}
