// One interface with a default body and two implementations, so a call through the interface has a
// declaration and every override to reach.

interface Renderer {
  fun render(): String = "default"
}

class BoldRenderer : Renderer {
  override fun render(): String = boldLeaf()
}

class PlainRenderer : Renderer {
  override fun render(): String = plainLeaf()
}

fun entry(renderer: Renderer): String = renderer.render()

fun boldLeaf(): String = "bold"

fun plainLeaf(): String = "plain"
