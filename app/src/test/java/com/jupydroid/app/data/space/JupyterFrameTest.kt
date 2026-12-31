package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The total decoder every kernel frame reader shares. */
class JupyterFrameTest {
  @Test
  fun anyDecodesAValidFrame() {
    val frame = """{"header":{"msg_type":"status"}}"""

    val decoded = JupyterFrame.any(frame)

    assertEquals("status", with(JupyterFrame) { decoded?.msgType() })
  }

  @Test
  fun anyAnswersNullForAnUnparseableFrame() {
    assertNull(JupyterFrame.any("not json"))
  }
}
