package com.jupydroid.app.domain.model

import com.jupydroid.app.domain.port.KernelPreference
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The three `cell_type`s nbformat 4 defines.
 *
 * [RAW] is the one that never reaches a kernel and never renders: `RawCell` is an editor and
 * nothing else (`packages/cells/src/widget.ts:2671-2694`), and `runCell`'s switch falls through to
 * `default: break` for it (`packages/notebook/src/cellexecutor.ts:140-141`). nbconvert is what it
 * is for, which is why its metadata carries a `format`.
 */
enum class CellKind { CODE, MARKDOWN, RAW }

/**
 * The nbformat object this was read from, kept verbatim so saving cannot destroy what the app
 * does not model - `tags`, `slideshow`, `attachments`, a widget's mime payload, an output's own
 * metadata. Empty for anything the app created itself.
 *
 * nbformat is an **open** format and says so in its own types: every interface in JupyterLab's
 * `packages/nbformat/src/index.ts` extends `PartialJSONObject`. "These keys, plus anything else"
 * is the contract, so a writer that rebuilds a cell from the fields it recognises is a shredder.
 * Preserving the remainder is the same idea protobuf calls unknown-field retention.
 *
 * It rides on the domain type rather than being merged from disk at save time because a
 * duplicated cell has a new id: there would be nothing on disk to merge it with, and JupyterLab's
 * duplicate keeps the original's metadata by cloning its JSON.
 */
typealias PreservedJson = JsonObject

data class Cell(
  val id: String,
  val kind: CellKind,
  val source: String,
  /** What the kernel last produced for this cell; persisted in nbformat like Jupyter's. */
  val outputs: List<CellOutput> = emptyList(),
  val executionCount: Int? = null,
  /**
   * Collapsed source. A view state, but a persisted one - Jupyter writes it into the cell's
   * metadata so a notebook opens the way it was left.
   */
  val sourceHidden: Boolean = false,
  /** Collapsed outputs. Independent of [sourceHidden], and stored under a different key. */
  val outputsHidden: Boolean = false,
  /**
   * This heading is hiding the cells under it - the section it owns, not a half of itself.
   *
   * Persisted like the two above and under a third key again, `jp-MarkdownHeadingCollapsed`
   * (`packages/cells/src/widget.ts:156`, `:2263-2276`). Meaningless on a cell that heads nothing,
   * and the transforms refuse to set it there; which cells it *hides* is derived rather than
   * stored, because the reference recomputes that itself
   * (`com.jupydroid.app.ui.editor.hiddenCellIds`).
   */
  val headingCollapsed: Boolean = false,
  /**
   * The output area is bounded and scrolls rather than growing with its content -
   * `notebook:toggle-output-scrolling`. Code cells only, like the reference's own
   * `outputsScrolled` (`packages/cells/src/widget.ts:1464-1474`).
   *
   * Persisted like the three collapse flags above and under a **fourth** key again,
   * `metadata.scrolled` - written only when true and deleted when false
   * (`widget.ts:1511-1526`, `saveScrolledState`). nbformat also allows the string `"auto"`
   * there, which JupyterLab reads as unscrolled and says so in its own comment ("We don't have
   * the notion of 'auto' scrolled, so we make it false", `widget.ts:1532-1537`); this app has no
   * third state to distinguish it from `false` with, so it reads - and, on the next save,
   * writes - the same way.
   */
  val outputsScrolled: Boolean = false,
  /** See [PreservedJson]. Copied by `copy`, so a duplicated cell keeps its neighbour's too. */
  val preserved: PreservedJson = JsonObject(emptyMap()),
)

/**
 * A notebook's content. Deliberately **without** a "last updated" time: when it was last written
 * is a fact about the stored file, not about the cells, and a field here would be one a caller
 * could set and a writer would have to remember to honour. It is
 * [com.jupydroid.app.domain.model.WorkspaceEntry.updatedAt]'s, read off the file when the
 * workspace is listed - which is where the reference keeps it too (`last_modified`).
 */
data class Notebook(
  val id: String,
  val title: String,
  val kernelId: String,
  val cells: List<Cell>,
  /** See [PreservedJson]: `language_info`, `widgets`, `authors` and anything a newer tool wrote. */
  val preserved: PreservedJson = JsonObject(emptyMap()),
) {
  /** `metadata.language_info.name` - `NotebookModel.defaultKernelLanguage` (`model.ts:235-237`). */
  val kernelLanguage: String?
    get() = metadataString("language_info", "name")

  /**
   * `Context._populate`'s seed (`docregistry/src/context.ts:587-595`): `kernelspec.name` plus
   * `language_info.name` - the two halves `getDefaultKernel` resolves a session's kernel from
   * [kernelId] is the name, already defaulted for a file that named none.
   */
  val kernelPreference: KernelPreference
    get() = KernelPreference(name = kernelId, language = kernelLanguage)

  /**
   * `_updateSpec` (`notebook/panel.ts:248-258`): the kernel that binds is written as
   * `metadata.kernelspec = {name, display_name, language}` - the object *replaced*, which is why
   * a [spec] the catalogue lacks leaves only `name` behind rather than keeping the old kernel's
   * display name to lie about the new one.
   */
  fun withKernelSpec(name: String, spec: KernelSpec?): Notebook {
    val kernelspec = buildJsonObject {
      put("name", name)
      spec?.let {
        put("display_name", it.displayName)
        put("language", it.language)
      }
    }
    return copy(
      kernelId = name,
      preserved = JsonObject(
        preserved + ("metadata" to JsonObject(metadataObject() + ("kernelspec" to kernelspec))),
      ),
    )
  }

  private fun metadataObject(): JsonObject = preserved["metadata"] as? JsonObject ?: JsonObject(emptyMap())

  /**
   * A field the app preserves, read as data (ADR-0205): nbformat is an open format, so the value
   * another tool wrote may not be the string it promises. `jsonPrimitive` throws on an object,
   * which the editor drew as the notebook's whole error, and reads a JSON null as the literal
   * `"null"`, which the kernel picker drew as *Start null Kernel*. Absent reads as no value.
   */
  private fun metadataString(section: String, key: String): String? =
    ((metadataObject()[section] as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull
}
