package cases

// NoElse's predicate, pinned: one finding per `else` keyword — each link of an `else if` chain is
// its own `else` — plus one per `else ->` entry of a `when`. An `if` without `else` and an
// exhaustive `when` without `else` are the shapes the rule wants and report nothing.
@Suppress("unused")
object ElseBranches {
  fun oneElse(flag: Boolean): Int =
    if (flag) {
      1
    } else {
      0
    }
  // ^ one finding, at the `else` keyword.

  fun elseIfChain(value: Int): Int =
    if (value < 0) {
      -1
    } else if (value == 0) {
      0
    } else {
      1
    }
  // ^ two findings: the chain carries two `else` keywords and each counts on its own.

  fun whenElse(input: String): Int =
    when (input) {
      "a" -> 1
      else -> 2
    }
  // ^ one finding, at the `else ->` entry.

  fun whenElseOnSubjectWithoutSealed(input: Int): Int =
    when {
      input > 0 -> 1
      else -> 0
    }
  // ^ one finding: a `when` without a subject still counts its `else ->`.

  fun noElse(flag: Boolean): Int {
    if (flag) {
      return 1
    }
    return 0
  }
  // ^ zero findings: an `if` with no `else` branch.

  enum class State { ON, OFF }

  fun exhaustiveWhen(state: State): Int =
    when (state) {
      State.ON -> 1
      State.OFF -> 0
    }
  // ^ zero findings: an exhaustive `when` over a sealed type or enum needs no `else` — the shape
  // the rule steers toward (jupyterlab's switch-exhaustiveness-check is the same idea for `switch`).
}
