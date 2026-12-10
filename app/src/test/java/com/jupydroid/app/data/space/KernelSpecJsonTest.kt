package com.jupydroid.app.data.space

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A `kernel.json` read as the picker's [com.jupydroid.app.domain.model.KernelSpec], including the
 * `argv[0]` that makes the spec's interpreter available to the language server.
 */
class KernelSpecJsonTest {
  private fun spec(json: String) = kernelSpecOf("env", Json.parseToJsonElement(json).jsonObject)

  @Test
  fun theInterpreter_isTheSpecsOwnArgv0() {
    val spec = spec(
      """{"argv":["/home/jupydroid/p/.venv/bin/python","-c","x"],""" +
        """"display_name":"Python (p/.venv)","language":"python"}""",
    )

    assertEquals("/home/jupydroid/p/.venv/bin/python", spec?.interpreter)
  }

  @Test
  fun aSpecWithNoArgv_hasNoInterpreter() {
    assertNull(spec("""{"display_name":"Python 3","language":"python"}""")?.interpreter)
  }

  @Test
  fun aSpecWithNoDisplayName_isNotASpec() {
    assertNull(spec("""{"argv":["/usr/bin/python3"],"language":"python"}"""))
  }
}
