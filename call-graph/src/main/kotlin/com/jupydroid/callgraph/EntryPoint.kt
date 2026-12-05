package com.jupydroid.callgraph

/**
 * The four ways control enters our code from outside it. Each is a family the census pins to a
 * predicate (`EntryPointCensus`), and the walk starts at every member of every family.
 */
enum class EntryPointFamily {
  /** An override of a declaration that is not ours — the platform or a library invokes it. */
  PLATFORM_CALLBACK,

  /** A public ViewModel method a composable callback invokes — a tap or a keypress reaches it. */
  UI_EVENT,

  /** A lambda body the runtime invokes: `launch`, `collect`, `LaunchedEffect`, … */
  RUNTIME_BODY,

  /** A `@Composable` function — the runtime re-invokes it whenever the state it reads changes. */
  RECOMPOSITION,
}

/**
 * One place control enters our code: the family it belongs to, the declaration it starts at, and
 * where that declaration is written.
 *
 * ```
 * EntryPoint(EntryPointFamily.RECOMPOSITION, "EditorScreen", "app/src/main/…/EditorScreen.kt", 44)
 * ```
 */
data class EntryPoint(val family: EntryPointFamily, val name: String, val path: String, val line: Int)
