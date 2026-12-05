package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.LanguageCapabilities
import com.jupydroid.app.domain.port.LanguageEdit
import com.jupydroid.app.domain.port.LanguageFormatOptions
import com.jupydroid.app.domain.port.LanguagePosition
import com.jupydroid.app.domain.port.LanguageRange
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The markup kinds we declare wherever a server may answer markup - hover and resolve share the list. */
private fun markupFormats(): JsonArray = buildJsonArray {
  add("markdown")
  add("plaintext")
}

/**
 * The JSON shapes LSP methods carry, kept off [StdioLanguageServer] so the adapter holds the
 * lifecycle and this holds the wire - request params out, reply elements in.
 */
internal object LspWire {
  /**
   * The `initialize` params, mirroring `initializeParams()` in the reference's
   * `packages/lsp/src/connection.ts` (`processId`/`rootUri`/`workspaceFolders` null), with
   * `positionEncodings: ["utf-16"]` declared because utf-16 is the count a Compose text field
   * already keeps.
   */
  fun initializeParams(): JsonObject = buildJsonObject {
    put("processId", JsonNull)
    put("rootUri", JsonNull)
    put("initializationOptions", JsonNull)
    put("workspaceFolders", JsonNull)
    putJsonObject("clientInfo") { put("name", "jupydroid") }
    put("capabilities", capabilitiesJson())
  }

  /**
   * The `initialize` reply's capability surface. `completionProvider` answers `true` **or** an
   * options object (`resolveProvider`, `triggerCharacters`) - absent-or-false is the only no.
   * `positionEncoding` defaults to `utf-16`, the protocol's own default.
   */
  fun capabilitiesFrom(result: JsonElement?): LanguageCapabilities {
    val caps = result?.jsonObject?.get("capabilities") as? JsonObject ?: JsonObject(emptyMap())
    return LanguageCapabilities(
      completionProvider = offered(caps["completionProvider"]),
      // `signatureHelpProvider` takes the same boolean-or-options shape - pylsp's reply is
      // the object form (`triggerCharacters: ["(", ",", "="]`, measured off the shipped pylsp).
      signatureHelpProvider = offered(caps["signatureHelpProvider"]),
      // `definitionProvider` takes the same boolean-or-options shape (`DefinitionOptions`
      // is only `workDoneProgress`) - pylsp's reply is the plain `true` the probe captured.
      definitionProvider = offered(caps["definitionProvider"]),
      // `documentRangeFormattingProvider` - the same shape again (`workDoneProgress` alone),
      // and pylsp's probe-measured `true`.
      documentRangeFormattingProvider = offered(caps["documentRangeFormattingProvider"]),
      // `renameProvider` - boolean or `RenameOptions` (`prepareProvider`) - pylsp's own
      // reply is a plain `true`, measured off the shipped pylsp.
      renameProvider = offered(caps["renameProvider"]),
      positionEncoding = result?.jsonObject?.get("positionEncoding")
        ?.jsonPrimitive?.contentOrNull ?: "utf-16",
      // `hoverProvider` is a plain boolean, and LSP's rule that an undeclared capability is an
      // unsupported one makes `!= true` the gate - pylsp answers `true` explicitly.
      hoverProvider = (caps["hoverProvider"] as? JsonPrimitive)?.booleanOrNull == true,
    )
  }

  /** `true` or an options object both mean the feature is there - only absent-or-`false` is no. */
  private fun offered(provider: JsonElement?): Boolean =
    provider != null && provider != JsonNull && (provider as? JsonPrimitive)?.booleanOrNull != false

  /** A `didOpen`'s `textDocument` - uri, language id, initial version, and the whole text. */
  fun didOpenParams(uri: String, languageId: String, text: String): JsonObject = buildJsonObject {
    putJsonObject("textDocument") {
      put("uri", uri)
      put("languageId", languageId)
      put("version", 0)
      put("text", text)
    }
  }

  /** A whole-text `didChange` - the reference's own `sendFullTextChange` shape. */
  fun didChangeParams(uri: String, version: Int, text: String): JsonObject = buildJsonObject {
    putJsonObject("textDocument") {
      put("uri", uri)
      put("version", version)
    }
    put("contentChanges", JsonArray(listOf(buildJsonObject { put("text", text) })))
  }

  fun didCloseParams(uri: String): JsonObject = buildJsonObject {
    putJsonObject("textDocument") { put("uri", uri) }
  }

  /**
   * `TextDocumentPositionParams` - the params every point-in-document request shares
   * (`completion`, `hover`, `definition`, …): which document, and where in it.
   */
  fun positionParams(uri: String, position: LanguagePosition): JsonObject = buildJsonObject {
    putJsonObject("textDocument") { put("uri", uri) }
    putJsonObject("position") {
      put("line", position.line)
      put("character", position.character)
    }
  }

  /**
   * `DocumentRangeFormattingParams` - the document, the range, and the `options` object the
   * spec requires: `tabSize`/`insertSpaces` from the editor's own indentation setting.
   */
  fun rangeFormattingParams(uri: String, range: LanguageRange, options: LanguageFormatOptions): JsonObject =
    buildJsonObject {
      putJsonObject("textDocument") { put("uri", uri) }
      put("range", rangeJson(range))
      putJsonObject("options") {
        put("tabSize", options.tabSize)
        put("insertSpaces", options.insertSpaces)
      }
    }

  /**
   * `RenameParams` - the `TextDocumentPositionParams` every point-in-document ask shares,
   * plus `newName`, the one field a rename adds to them.
   */
  fun renameParams(uri: String, position: LanguagePosition, newName: String): JsonObject = buildJsonObject {
    positionParams(uri, position).forEach { (key, value) -> put(key, value) }
    put("newName", newName)
  }

  internal fun languageRange(range: JsonObject): LanguageRange? =
    (range["start"] as? JsonObject)?.let(::languagePosition)?.let { start ->
      (range["end"] as? JsonObject)?.let(::languagePosition)?.let { LanguageRange(start, it) }
    }

  private fun languagePosition(pos: JsonObject): LanguagePosition? =
    pos["line"]?.jsonPrimitive?.intOrNull?.let { line ->
      pos["character"]?.jsonPrimitive?.intOrNull?.let { LanguagePosition(line, it) }
    }
}

/**
 * What this client declares it speaks, one level under `initialize`'s params.
 * `completionItem.documentationFormat` tells the server which markup a `completionItem/resolve`
 * may answer in - pylsp's docstring renderer emits markdown when the client names it.
 * `snippetSupport` stays undeclared on purpose: with `include_params` on, declaring it would put
 * literal `${1:}` placeholders into `insertText`, which nothing here tab-stops.
 * `hover.contentFormat` is the same declaration on the hover side, which `pylsp_hover` reads to
 * pick a markup kind (defaulting to markdown when absent). File-level the way
 * [textEditFrom] is: detekt's `TooManyFunctions` caps the [LspWire] object.
 */
private fun capabilitiesJson(): JsonObject = buildJsonObject {
  putJsonObject("textDocument") {
    put("completion", completionCapabilities())
    put("hover", hoverCapabilities())
  }
  put("general", generalCapabilities())
}

/** The position encodings this client reads, declared once beside the capabilities that name them. */
private fun generalCapabilities(): JsonObject = buildJsonObject {
  putJsonArray("positionEncodings") { add("utf-16") }
}

/** The resolve-side declaration alone, so the `completionItem` object sits one level deep. */
private fun completionCapabilities(): JsonObject = buildJsonObject {
  putJsonObject("completionItem") { put("documentationFormat", markupFormats()) }
}

private fun hoverCapabilities(): JsonObject = buildJsonObject {
  put("contentFormat", markupFormats())
}

/** A `Range` - its start and end, each a `Position` - one level below the params that carry it. */
private fun rangeJson(range: LanguageRange): JsonObject = buildJsonObject {
  put("start", positionJson(range.start))
  put("end", positionJson(range.end))
}

private fun positionJson(position: LanguagePosition): JsonObject = buildJsonObject {
  put("line", position.line)
  put("character", position.character)
}

/**
 * One `TextEdit` - the leaf `range`/`newText` pair every edit-carrying reply shares:
 * `rangeFormatting`'s `TextEdit[]` and `rename`'s `WorkspaceEdit` alike. An entry missing
 * either half falls out rather than splice half an edit. File-level rather than an
 * [LspWire] member the way [markupFormats] is - detekt's `TooManyFunctions` asked, and the
 * leaves replies share do not belong to the params object.
 */
internal fun textEditFrom(element: JsonElement): LanguageEdit? {
  val edit = element as? JsonObject
  val range = (edit?.get("range") as? JsonObject)?.let(LspWire::languageRange)
  val newText = edit?.get("newText")?.jsonPrimitive?.contentOrNull
  if (range == null || newText == null) return null
  return LanguageEdit(range, newText)
}
