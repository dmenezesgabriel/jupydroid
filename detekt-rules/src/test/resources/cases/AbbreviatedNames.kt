package cases

// NoAbbreviatedNames's predicate, pinned: a declaration's name is a finding when any of its
// camelCase or snake_case tokens is in the rule's `abbreviations` dictionary, and the dictionary
// applies to every named declaration —
// class, object, function, property and parameter, the catch parameter included. Two classes of
// carve-out the dictionary never contains: single letters Kotlin makes idiomatic (`it`, `e`, `i`,
// `j`, `k`, `x`, `y`, `z`) and names nobody could lengthen (`onCreate` stays `onCreate` — only
// names this codebase declares are checked, overrides included since they repeat the inherited
// name here). The dictionary itself is pinned from the census report, not from taste; this fixture
// uses a sample list (`mgr`, `calc`, `num`, `tmp`, `btn`, `cfg`) to pin the mechanism.
@Suppress("unused")
class Mgr {
  // ^ one finding: class names count.
  fun calc(num: Int): Int {
    // ^ two findings: `calc` and `num` — functions and parameters both count.
    val tmp = num + 1
    // ^ one finding: local properties count.
    return tmp
  }

  fun calcTotal(num: Int): Int = num + 1
  // ^ two findings: `calc` inside `calcTotal` — a name matches when any of its camelCase or
  // snake_case tokens is in the dictionary, not only when the whole name is — plus `num`.

  val btn = "press"
  // ^ one finding: member properties count.
}

object Cfg {
  // ^ one finding: objects count.
  val repo = "jupydroid"
  // ^ `repo` is only a finding if the dictionary lists it — the dictionary is the whole contract.
}

fun readInput(i: Int, e: Exception): Int {
  // ^ zero findings: `i` and `e` are on the carve-out list.
  var count = 0
  for (x in 1..i) {
    count += x
  }
  // ^ `x` (and `i`, `j`, `k`, `y`, `z` in their roles) are carve-outs, never findings.
  try {
    return e.message!!.length
  } catch (inner: IllegalStateException) {
    return -1
  }
  // ^ `inner` is a catch parameter like any other: checked against the dictionary.
}
