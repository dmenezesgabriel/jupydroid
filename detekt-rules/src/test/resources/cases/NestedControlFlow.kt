package cases

// NestedControlFlowDepth's predicate, pinned: depth is the count of enclosing control-flow
// constructs — `if`, `when`, `for`, `while`, `do..while`, `try`/`catch` — plus lambdas, which add
// one level each (a `let`, `apply` or Compose content block still nests what it wraps). A nested
// *named* declaration — a local function or a class — starts its own count. The reported depth is
// the maximum inside one function body; `catch`/`finally` are parts of their `try`, not extra
// levels of their own.
@Suppress("unused")
object NestedControlFlow {
  fun flat(items: List<Int>): Int {
    var total = 0
    for (item in items) {
      total += item
    }
    return total
  }
  // ^ depth 1: a single construct is "one level", allowed at the rule's threshold.

  fun ifInsideFor(items: List<Int>): Int {
    var total = 0
    for (item in items) {
      if (item > 0) {
        total += item
      }
    }
    return total
  }
  // ^ depth 2: a construct inside a construct.

  fun lambdaAddsOneLevel(items: List<Int>): Int =
    items.fold(0) { total, item ->
      if (item > 0) {
        total + item
      } else {
        total
      }
    }
  // ^ depth 2: the fold's lambda is one level, the `if` inside it is two.

  fun controlThroughLambda(items: List<Int>): Int {
    var total = 0
    for (item in items) {
      item.let {
        if (it > 0) {
          total += it
        }
      }
    }
    return total
  }
  // ^ depth 3: `for` → lambda → `if`. The lambda adds a level without breaking the count.

  fun localFunctionResets(items: List<Int>): Int {
    var total = 0
    for (item in items) {
      if (item > 0) {
        fun bump(): Int = item + 1
        total = bump()
      }
    }
    return total
  }
  // ^ `bump` is a named declaration: its own body starts a fresh count, so `item + 1` sits at
  // depth 0 inside `bump` even though `bump` is declared at depth 2.

  fun tryCountsOnce(input: String): Int =
    try {
      input.toInt()
    } catch (e: NumberFormatException) {
      0
    }
  // ^ depth 1: `try` is the construct; `catch` is part of it, not another level.

  fun ifInsideCatch(input: String): Int =
    try {
      input.toInt()
    } catch (e: NumberFormatException) {
      if (input.isEmpty()) {
        -1
      } else {
        0
      }
    }
  // ^ depth 2: a construct inside the `catch` block nests under the `try`.
}
