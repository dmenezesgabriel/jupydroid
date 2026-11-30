// One positive per entry-point family, and the shapes each family must leave alone.

class PlatformEntry : Comparable<PlatformEntry> {
  override fun compareTo(other: PlatformEntry): Int = helper() // PLATFORM_CALLBACK
}

interface LocalCallback {
  fun onLocal()
}

class LocalOverride : LocalCallback {
  override fun onLocal() = helper() // not a platform callback: the supertype is ours
}

abstract class ViewModel

class ScreenModel : ViewModel() {
  fun runIt() = helper() // UI_EVENT: a public ViewModel method a composable calls
  private fun hidden() = helper() // not public, so not a UI event
}

annotation class Composable

@Composable
fun Screen(model: ScreenModel) { // RECOMPOSITION
  model.runIt()
  launch { helper() } // RUNTIME_BODY: the lambda is invoked by the runtime, not by a call site
}

fun launch(block: () -> Unit) = block()

fun helper() {}
