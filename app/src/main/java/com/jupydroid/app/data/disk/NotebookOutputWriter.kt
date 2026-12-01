package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.MimeBundle
import com.jupydroid.app.domain.model.StreamName
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Writes a [CellOutput] back in the nbformat shape Jupyter itself would have written. */
fun CellOutput.toFileOutput(): JsonElement = when (this) {
  is CellOutput.Stream -> toStreamJson()
  is CellOutput.ExecuteResult -> toExecuteResultJson()
  is CellOutput.DisplayData -> toDisplayDataJson()
  is CellOutput.Error -> toErrorJson()
  // Instructions to the front end rather than results, so nbformat has no shape for them.
  is CellOutput.ClearOutput, is CellOutput.DisplayUpdate -> JsonObject(emptyMap())
}

private fun CellOutput.Stream.toStreamJson() = buildJsonObject {
  put("output_type", "stream")
  put("name", name.fileName())
  put("text", text.splitIntoJsonLines())
}

private fun StreamName.fileName(): String = when (this) {
  StreamName.STDOUT -> "stdout"
  StreamName.STDERR -> "stderr"
  StreamName.STDIN -> "stdin"
}

private fun CellOutput.ExecuteResult.toExecuteResultJson() = buildJsonObject {
  put("output_type", "execute_result")
  put("execution_count", executionCount)
  put("data", mimeBundle.toJsonData())
  put("metadata", metadata)
}

// `displayId` is not written: it is the session's `transient`, which nbformat has no field for.
private fun CellOutput.DisplayData.toDisplayDataJson() = buildJsonObject {
  put("output_type", "display_data")
  put("data", mimeBundle.toJsonData())
  put("metadata", metadata)
}

private fun CellOutput.Error.toErrorJson() = buildJsonObject {
  put("output_type", "error")
  put("ename", name)
  put("evalue", value)
  put("traceback", buildJsonArray { traceback.forEach { add(JsonPrimitive(it)) } })
}

private fun MimeBundle.toJsonData(): JsonObject = splitIntoLines()
