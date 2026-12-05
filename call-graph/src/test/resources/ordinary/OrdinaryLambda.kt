// An ordinary (non-runtime) lambda is invoked synchronously by its callee, so its calls belong to
// the enclosing declaration's path — unlike a runtime-body lambda's.

annotation class Composable

@Composable
fun outer() {
  each { helper() }
}

fun each(block: () -> Unit) = block()

fun helper() {}
