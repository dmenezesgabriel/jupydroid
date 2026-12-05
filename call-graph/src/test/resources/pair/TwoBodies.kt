// Two runtime-invoker lambdas on one line: each entry point must resolve to *its* lambda, not the
// first lambda on that line — the invoker name in the entry name is the discriminant.

annotation class Composable

@Composable
fun outer() {
  launch { a() }; collect { b() }
}

fun launch(block: () -> Unit) = block()

fun collect(block: () -> Unit) = block()

fun a() {}

fun b() {}
