package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageMarkup
import com.jupydroid.app.domain.port.LanguageMarkupKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The `contents` shapes a `textDocument/hover` reply may carry.
 *
 * Kept off [LspWire] for the same reason the wire is off the adapter: one home per kind of
 * shape, and these are the five `MarkedString`/`MarkupContent` spellings LSP allows where
 * [LspWire] holds the request params and item replies.
 */
internal object LspMarkup {
  /**
   * A `textDocument/hover` reply's `result`. Null, an absent `contents`, and blank contents all
   * answer "nothing here" - pylsp's off-symbol reply is `{"contents": ""}` (its `hover.py`'s own
   * `if not definition`), not a JSON `null` - and an empty hover is worth no popup.
   */
  fun hoverFrom(result: JsonElement?): LanguageHover? {
    val reply = result as? JsonObject ?: return null
    return contentsOf(reply["contents"])?.let { markup ->
      LanguageHover(markup, (reply["range"] as? JsonObject)?.let(LspWire::languageRange))
    }
  }

  /**
   * `contents` as one [LanguageMarkup] whatever its wire form: `MarkupContent` passes through,
   * a bare `MarkedString` reads as markdown, a `{language, value}` one becomes its fenced
   * block, and `MarkedString[]` joins the three forms with blank lines - the same flattening
   * VS Code's `MarkedString` renderer does before display.
   */
  private fun contentsOf(contents: JsonElement?): LanguageMarkup? = objectOrArrayMarkup(contents)
    ?: markedString(contents)?.let { LanguageMarkup(LanguageMarkupKind.MARKDOWN, it) }

  /** The two container forms a `contents` may carry; null leaves the primitive forms to the caller. */
  private fun objectOrArrayMarkup(contents: JsonElement?): LanguageMarkup? {
    val objectContents = contents as? JsonObject
    if (objectContents != null) return markupObject(objectContents)
    return (contents as? JsonArray)?.let(::joinedMarkup)
  }

  /** `MarkedString[]`: the three forms joined with blank lines, as VS Code's renderer flattens them. */
  private fun joinedMarkup(parts: JsonArray): LanguageMarkup? {
    val strings = parts.mapNotNull { markedString(it) }
    val joined = strings.joinToString("\n\n")
    val nonEmpty = joined.takeIf { it.isNotEmpty() }
    return nonEmpty?.let { LanguageMarkup(LanguageMarkupKind.MARKDOWN, it) }
  }

  /** `MarkupContent` (`{kind, value}`) or the `MarkedString` object (`{language, value}`). */
  private fun markupObject(contents: JsonObject): LanguageMarkup? {
    val value = contents["value"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
    val kind = contents["kind"]?.jsonPrimitive?.contentOrNull
    return languageMarkupOf(kind, value, contents["language"])
  }

  /** A `MarkupContent` names its kind; a `MarkedString` object implies markdown around its code span. */
  private fun languageMarkupOf(kind: String?, value: String, language: JsonElement?): LanguageMarkup {
    if (kind == null) return LanguageMarkup(LanguageMarkupKind.MARKDOWN, markedCode(language, value))
    return LanguageMarkup(markupKindOf(kind), value)
  }

  /** One `MarkedString` as markdown text - a code span is its fence, a bare one passes through. */
  private fun markedString(item: JsonElement?): String? {
    if (item !is JsonObject) return item?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
    return item["value"]?.jsonPrimitive?.contentOrNull
      ?.takeIf(String::isNotBlank)
      ?.let { markedCode(item["language"], it) }
  }

  private fun markedCode(language: JsonElement?, value: String): String =
    "```${language?.jsonPrimitive?.contentOrNull.orEmpty()}\n$value\n```"

  private fun markupKindOf(kind: String): LanguageMarkupKind =
    LanguageMarkupKind.MARKDOWN.takeIf { kind == "markdown" } ?: LanguageMarkupKind.PLAINTEXT

  /**
   * `documentation` is `string | MarkupContent` wherever LSP carries it - signatures and
   * their parameters included. A bare string renders as markdown (`parameterHintsWidget.ts`
   * feeds docs through its markdown renderer, same as `MarkedString` here), and a blank
   * `value` - pylsp's signature reply is `{"kind": "markdown", "value": ""}` - is no
   * documentation at all: `parameterHints.css` `.docs.empty` is `display: none`.
   */
  fun documentationOf(element: JsonElement?): LanguageMarkup? {
    if (element is JsonObject) return markupObject(element)
    return element?.jsonPrimitive?.contentOrNull
      ?.takeIf(String::isNotBlank)
      ?.let { LanguageMarkup(LanguageMarkupKind.MARKDOWN, it) }
  }
}
