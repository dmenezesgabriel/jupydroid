package cases

// OneDotPerExpression's predicate, pinned: every `.` and `?.` in one expression is a link, and two
// or more is a finding — `a.b` is the most a caller may reach. `::` is not traversal and does not
// count. Two documented exemptions: a chain whose head resolves to a package or type name
// (`kotlin.collections.listOf(...)`) is qualification, not traversal — so the rule resolves types
// (`RequiresAnalysisApi`) — and a chain through a receiver of a type on the rule's `builderTypes`
// config list is a builder, not a train wreck.
@Suppress("unused")
object DotChains {
  fun oneDot(builder: StringBuilder): Int =
    builder.capacity()
  // ^ zero findings: one dot is the allowance.

  fun twoDots(builder: StringBuilder): Int =
    builder.append("x").length
  // ^ one finding: `builder` → `append` → `length` is two links.

  fun safeCallChain(text: String?): Int? =
    text?.trim()?.length
  // ^ one finding: `?.` counts the same as `.` — safe-call traversal is still traversal.

  fun packageQualifiedHead(): List<Int> =
    kotlin.collections.listOf(1, 2)
  // ^ zero findings: the head `kotlin.collections` resolves to a package — qualification, not
  // traversal — even though the expression carries two dots.

  fun builderExempt(): String =
    StringBuilder().append("a").append("b").toString()
  // ^ zero findings when `java.lang.StringBuilder` is on `builderTypes`: each call returns the
  // same builder — the documented exemption — rather than another object's internals.

  fun callableReference(): (String) -> Int =
    String::length
  // ^ zero findings: `::` is a reference, not a traversal.
}
