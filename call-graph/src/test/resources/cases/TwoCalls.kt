// The walk's smallest shape: two calls in a row, so an entry point, a middle and a leaf each have a
// declaration a resolved edge can point at.
fun entry(): Int = middle()

fun middle(): Int = leaf()

fun leaf(): Int = 42
