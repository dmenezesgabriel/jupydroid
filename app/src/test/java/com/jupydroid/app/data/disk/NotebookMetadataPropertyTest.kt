package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.Notebook
import com.jupydroid.app.property.PropertyRuns
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A notebook another tool wrote, over the class of shapes its fields can hold rather than the two
 * examples an advisory carried (ADR-0205, ADR-0211).
 *
 * nbformat is an open format - every interface in JupyterLab's `packages/nbformat/src/index.ts`
 * extends `PartialJSONObject` - so a preserved field may be an object, an array, a number or a
 * null where its type promises a string. The rule is that a field the app **preserves** is read as
 * data and never validated: the file opens with its cells, a value of the wrong shape reads as *no
 * value*, and what the app does not own is written back verbatim.
 *
 * The oracle for "wrong shape" is written here from that sentence, not from `metadataString`: an
 * object, an array and a JSON null are no language, a primitive's content is. Nothing asserts a
 * private reader, so a change of reader keeps the test as long as the file still opens.
 */
class NotebookMetadataPropertyTest {
  @get:Rule
  val temp = TemporaryFolder()

  @Test
  fun aNotebookOpensWithItsCellsWhateverItsOtherFieldsHold() {
    PropertyRuns.forAll(notebooks()) { drawn -> assertOpened(drawn) }
  }

  /** A primitive reads as its content; an object, an array and a JSON null read as no language. */
  @Test
  fun theLanguageIsWhatTheFieldHoldsAndNoValueForAShapeWithoutOne() {
    PropertyRuns.forAll(notebooks()) { drawn -> assertLanguage(drawn) }
  }

  /** The four collapse flags are values a person may have edited by hand, so they read as data too. */
  @Test
  fun everyFlagIsHiddenExactlyWhenItIsTheBooleanTrue() {
    PropertyRuns.forAll(notebooks()) { drawn -> assertEveryFlag(drawn) }
  }

  /** What the app does not own survives a save: cell metadata, extra cell keys, notebook metadata. */
  @Test
  fun aSaveWritesBackEveryFieldTheAppDoesNotOwn() {
    PropertyRuns.forAll(notebooks()) { drawn -> assertSaveKeeps(drawn) }
  }

  /** What was written reads back as what was opened, so a save cannot lose a cell or a kernel. */
  @Test
  fun aSavedNotebookReadsBackTheSame() {
    PropertyRuns.forAll(notebooks()) { drawn -> assertSavedReadsBack(drawn) }
  }

  private fun assertOpened(drawn: DrawnNotebook) {
    val opened = read(drawn)
    val drawnCells = drawn.cells
    val cells = opened.cells
    assertEquals("cells", drawnCells.size, cells.size)
    cells.forEachIndexed { at, cell -> assertOpenedCell(drawnCells[at], cell, at) }
    val kernel = drawn.kernel
    assertEquals("kernel", kernel.name, opened.kernelId)
  }

  private fun assertOpenedCell(drawn: DrawnCell, cell: Cell, at: Int) {
    assertEquals("cell $at id", drawn.id, cell.id)
    assertEquals("cell $at kind", drawn.kind, cell.kind)
    assertEquals("cell $at source", drawn.text, cell.source)
    assertEquals("cell $at count", drawn.executionCount, cell.executionCount)
    assertFlags(drawn.flags, cell)
  }

  private fun assertLanguage(drawn: DrawnNotebook) {
    val opened = read(drawn)
    assertEquals("language from ${drawn.language}", expectedLanguage(drawn.language), opened.kernelLanguage)
  }

  private fun assertEveryFlag(drawn: DrawnNotebook) {
    val opened = read(drawn)
    val cells = opened.cells
    val drawnCells = drawn.cells
    drawnCells.forEachIndexed { at, drawnCell -> assertFlags(drawnCell.flags, cells[at]) }
  }

  /** Each flag is the Boolean `true` and nothing else: `"true"`, `1` and an object are not hidden. */
  private fun assertFlags(flags: DrawnFlags, cell: Cell) {
    assertEquals("source hidden", readsHidden(flags.sourceHidden), cell.sourceHidden)
    assertEquals("outputs hidden", readsHidden(flags.outputsHidden), cell.outputsHidden)
    assertEquals("heading collapsed", readsHidden(flags.headingCollapsed), cell.headingCollapsed)
    assertEquals("outputs scrolled", readsHidden(flags.scrolled), cell.outputsScrolled)
  }

  private fun assertSaveKeeps(drawn: DrawnNotebook) {
    val opened = read(drawn)
    val saved = opened.toFileJson()
    assertCellsPreserved(drawn, saved)
    assertNotebookPreserved(drawn, saved)
  }

  private fun assertCellsPreserved(drawn: DrawnNotebook, saved: JsonObject) {
    val cells = saved["cells"] as JsonArray
    val drawnCells = drawn.cells
    drawnCells.forEachIndexed { at, drawnCell -> assertCellPreserved(drawnCell, cells[at] as JsonObject, at) }
  }

  private fun assertCellPreserved(drawn: DrawnCell, saved: JsonObject, at: Int) {
    val metadata = saved["metadata"] as JsonObject
    val carriedMetadata = drawn.metadata
    carriedMetadata.forEach { (key, value) -> assertEquals("cell $at metadata '$key'", value, metadata[key]) }
    val extraKeys = drawn.extraKeys
    extraKeys.forEach { (key, value) -> assertEquals("cell $at key '$key'", value, saved[key]) }
  }

  private fun assertNotebookPreserved(drawn: DrawnNotebook, saved: JsonObject) {
    val metadata = saved["metadata"] as JsonObject
    val carriedMetadata = drawn.metadataExtra
    carriedMetadata.forEach { (key, value) -> assertEquals("metadata '$key'", value, metadata[key]) }
    val topLevel = drawn.topLevelExtra
    topLevel.forEach { (key, value) -> assertEquals("top-level '$key'", value, saved[key]) }
  }

  private fun assertSavedReadsBack(drawn: DrawnNotebook) {
    val opened = read(drawn)
    val written = opened.toFileJson()
    val again = readJson(written)
    assertEquals("cells", summaries(opened), summaries(again))
    assertEquals("kernel", opened.kernelId, again.kernelId)
    assertEquals("language", opened.kernelLanguage, again.kernelLanguage)
  }

  /** A cell as a save would see it, so two reads compare on what a person observes, not on JSON. */
  private fun summaries(notebook: Notebook): List<Triple<String, CellKind, String>> {
    val cells = notebook.cells
    return cells.map { cell -> summary(cell) }
  }

  private fun summary(cell: Cell): Triple<String, CellKind, String> = Triple(cell.id, cell.kind, cell.source)

  private fun read(drawn: DrawnNotebook): Notebook = readJson(drawn.json)

  private fun readJson(value: JsonObject): Notebook {
    val file = writeToTempFile(value)
    return json.readNotebook(file, NOTEBOOK)
  }

  private fun writeToTempFile(value: JsonObject): File {
    val file = temp.newFile()
    file.writeText(value.toString())
    return file
  }

  private companion object {
    const val NOTEBOOK = "Untitled.ipynb"

    val json = Json { ignoreUnknownKeys = true }
  }
}

/** What a primitive holds, and no language at all for a shape that is not one. */
private fun expectedLanguage(name: JsonElement?): String? {
  if (name is JsonPrimitive) return name.contentOrNull
  return null
}

/** The rule the four collapse keys are read by: hidden exactly when the value is the Boolean `true`. */
private fun readsHidden(value: JsonElement): Boolean = isBooleanTrue(value as? JsonPrimitive)

private fun isBooleanTrue(primitive: JsonPrimitive?): Boolean =
  primitive != null && !primitive.isString && primitive.content == "true"

/** One cell the generator wrote down: its own fields, and what the file carried beside them. */
private class DrawnCell(
  val id: String,
  val kind: CellKind,
  val source: DrawnSource,
  val carried: CarriedKeys,
  val executionCount: Int?,
) {
  val text: String get() = source.text

  val metadata: Map<String, JsonElement> get() = carried.metadata

  val extraKeys: Map<String, JsonElement> get() = carried.extraKeys

  val flags: DrawnFlags get() = carried.flags

  private val countJson: JsonElement = executionCount?.let { JsonPrimitive(it) } ?: JsonNull

  fun toJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("cell_type", cellTypeOf(kind))
    put("source", source.json)
    put("metadata", metadataJson())
    extraKeys.forEach { (key, value) -> put(key, value) }
    if (kind == CellKind.CODE) put("outputs", JsonArray(emptyList()))
    if (kind == CellKind.CODE) put("execution_count", countJson)
  }

  private fun metadataJson(): JsonObject = buildJsonObject {
    metadata.forEach { (key, value) -> put(key, value) }
    val flagsJson = flags.json
    flagsJson.forEach { (key, value) -> put(key, value) }
  }
}

/** The keys a file carried that the app does not model, kept apart from the four it owns. */
private class CarriedKeys(
  val metadata: Map<String, JsonElement>,
  val extraKeys: Map<String, JsonElement>,
  val flags: DrawnFlags,
)

/** `source` is a string or an array of lines, which are two spellings of one text. */
private class DrawnSource(val lines: List<String>, private val asLines: Boolean) {
  val text: String = lines.joinToString("")

  val json: JsonElement = sourceJson()

  private fun sourceJson(): JsonElement {
    if (asLines) return JsonArray(primitives())
    return JsonPrimitive(text)
  }

  private fun primitives(): List<JsonPrimitive> = lines.map { JsonPrimitive(it) }
}

/** The four collapse keys in one place, each holding a value the generator chose. */
private class DrawnFlags(
  val sourceHidden: JsonElement,
  val outputsHidden: JsonElement,
  val headingCollapsed: JsonElement,
  val scrolled: JsonElement,
) {
  val json: JsonObject = buildJsonObject {
    put("jupyter", buildJsonObject { put("source_hidden", sourceHidden) })
    put("collapsed", outputsHidden)
    put("jp-MarkdownHeadingCollapsed", headingCollapsed)
    put("scrolled", scrolled)
  }
}

/** One notebook as written: its cells, its kernel, the language field, and what it carried beside them. */
private class DrawnNotebook(
  val cells: List<DrawnCell>,
  val kernel: Kernel,
  val language: JsonElement,
  val metadataExtra: Map<String, JsonElement>,
  val topLevelExtra: Map<String, JsonElement>,
) {
  val json: JsonObject = buildJsonObject {
    put("cells", JsonArray(cellJson()))
    put("metadata", metadataJson())
    put("nbformat", 4)
    put("nbformat_minor", 5)
    topLevelExtra.forEach { (key, value) -> put(key, value) }
  }

  private fun cellJson(): List<JsonObject> = cells.map { cell -> cell.toJson() }

  private fun metadataJson(): JsonObject = buildJsonObject {
    put(
      "kernelspec",
      buildJsonObject {
        put("name", kernel.name)
        put("display_name", kernel.displayName)
      },
    )
    put("language_info", buildJsonObject { put("name", language) })
    metadataExtra.forEach { (key, value) -> put(key, value) }
  }
}

private class Kernel(val name: String, val displayName: String)

/** One cell's fields before it has an id, so a cell is a function of its position. */
private class CellDraft(val kind: CellKind, val source: DrawnSource, val carried: CarriedKeys)

private fun notebooks(): Generator<DrawnNotebook> = cells().flatMap { drawnCells -> notebookWith(drawnCells) }

private fun notebookWith(drawnCells: List<DrawnCell>): Generator<DrawnNotebook> =
  kernel().flatMap { drawnKernel -> withKernel(drawnCells, drawnKernel) }

private fun withKernel(drawnCells: List<DrawnCell>, drawnKernel: Kernel): Generator<DrawnNotebook> =
  languageAndExtras().map { rest -> notebookOf(drawnCells, drawnKernel, rest) }

private fun notebookOf(drawnCells: List<DrawnCell>, drawnKernel: Kernel, rest: Rest): DrawnNotebook =
  DrawnNotebook(drawnCells, drawnKernel, rest.language, rest.metadata, rest.topLevel)

/** The three fields that have nothing to do with the cells, drawn together so one `map` builds the file. */
private class Rest(
  val language: JsonElement,
  val metadata: Map<String, JsonElement>,
  val topLevel: Map<String, JsonElement>,
)

private fun languageAndExtras(): Generator<Rest> {
  val languageAndMetadata = Generator.zipWith(jsonValues(), entries(METADATA_KEYS)) { language, metadata ->
    language to metadata
  }
  return languageAndMetadata.flatMap { pair -> withExtras(pair) }
}

private fun withExtras(pair: Pair<JsonElement, Map<String, JsonElement>>): Generator<Rest> =
  entries(TOP_LEVEL_KEYS).map { topLevel -> Rest(pair.first, pair.second, topLevel) }

private fun cells(): Generator<List<DrawnCell>> =
  Generator.listsOf(IntDistribution.uniform(0, 3), cellSeeds()).map { seeds -> named(seeds) }

private fun named(seeds: List<Pair<CellDraft, Int>>): List<DrawnCell> =
  seeds.mapIndexed { at, seed -> cellAt(at, seed) }

private fun cellAt(at: Int, seed: Pair<CellDraft, Int>): DrawnCell {
  val draft = seed.first
  val count = seed.second
  return DrawnCell("c$at", draft.kind, draft.source, draft.carried, count.takeIf { draft.kind == CellKind.CODE })
}

private fun cellSeeds(): Generator<Pair<CellDraft, Int>> =
  Generator.zipWith(drafts(), Generator.integers(0, 99)) { draft, count -> draft to count }

private fun drafts(): Generator<CellDraft> =
  Generator.zipWith(kinds(), sources()) { kind, source -> kind to source }.flatMap { pair -> carried(pair) }

private fun carried(kindAndSource: Pair<CellKind, DrawnSource>): Generator<CellDraft> {
  val keys = Generator.zipWith(entries(CELL_METADATA_KEYS), entries(CELL_KEYS)) { metadata, extra -> metadata to extra }
  return keys.flatMap { pair -> drafted(kindAndSource, pair) }
}

private fun drafted(
  kindAndSource: Pair<CellKind, DrawnSource>,
  keys: Pair<Map<String, JsonElement>, Map<String, JsonElement>>,
): Generator<CellDraft> = flags().map { drawn ->
  CellDraft(kindAndSource.first, kindAndSource.second, CarriedKeys(keys.first, keys.second, drawn))
}

private fun kinds(): Generator<CellKind> = Generator.sampledFrom(CellKind.entries)

private fun sources(): Generator<DrawnSource> {
  val lines = Generator.listsOf(IntDistribution.uniform(0, 3), lineTexts())
  return Generator.zipWith(lines, Generator.booleans()) { drawn, asLines -> DrawnSource(drawn, asLines) }
}

private fun lineTexts(): Generator<String> =
  Generator.stringsOf(IntDistribution.uniform(0, 8), Generator.charsFrom("ab ü\n"))

private fun flags(): Generator<DrawnFlags> {
  val hidden = Generator.zipWith(jsonValues(), jsonValues()) { sourceHidden, outputsHidden ->
    sourceHidden to outputsHidden
  }
  return hidden.flatMap { pair -> moreFlags(pair) }
}

private fun moreFlags(pair: Pair<JsonElement, JsonElement>): Generator<DrawnFlags> =
  Generator.zipWith(jsonValues(), jsonValues()) { headingCollapsed, scrolled ->
    DrawnFlags(pair.first, pair.second, headingCollapsed, scrolled)
  }

private fun kernel(): Generator<Kernel> = Generator.sampledFrom(KERNELS)

/** Zero to three keys drawn from [keys], each with an arbitrary value; a repeated key keeps the last. */
private fun entries(keys: List<String>): Generator<Map<String, JsonElement>> {
  val pairs = Generator.zipWith(Generator.sampledFrom(keys), jsonValues()) { key, value -> key to value }
  return Generator.listsOf(IntDistribution.uniform(0, 3), pairs).map { drawn -> drawn.toMap() }
}

/** A value another tool could have written into a field that promises a string. */
private fun jsonValues(): Generator<JsonElement> {
  val primitive = primitives()
  val none: Generator<JsonElement> = Generator.constant(JsonNull)
  val lists: Generator<JsonElement> = Generator.listsOf(IntDistribution.uniform(0, 2), primitive).map { JsonArray(it) }
  val objects = objectValues(primitive)
  return Generator.anyOf(listOf(primitive, none, lists, objects))
}

private fun objectValues(primitive: Generator<JsonElement>): Generator<JsonElement> {
  val pairs = Generator.zipWith(Generator.sampledFrom(NESTED_KEYS), primitive) { key, value -> key to value }
  return Generator.listsOf(IntDistribution.uniform(0, 2), pairs).map { JsonObject(it.toMap()) }
}

/** The shapes that hold no value of their own; a container is built from these, never from itself. */
private fun primitives(): Generator<JsonElement> = Generator.frequency(
  4,
  Generator.stringsOf(IntDistribution.uniform(0, 5), Generator.charsFrom("ab ü")).map { JsonPrimitive(it) },
  3,
  Generator.integers(-5, 1000).map { JsonPrimitive(it) },
  2,
  Generator.sampledFrom(true, false).map { JsonPrimitive(it) },
)

private fun cellTypeOf(kind: CellKind): String = when (kind) {
  CellKind.CODE -> "code"
  CellKind.MARKDOWN -> "markdown"
  CellKind.RAW -> "raw"
}

private val KERNELS = listOf(
  Kernel("python3", "Python 3"),
  Kernel("xeus-python", "Xeus Python"),
  Kernel("julia", "Julia"),
)

/** Keys the app owns at each level are never generated: a save may rewrite or drop those. */
private val CELL_METADATA_KEYS = listOf("tags", "slideshow", "nbgrader", "format")

private val CELL_KEYS = listOf("attachments", "custom_cell_key")

private val METADATA_KEYS = listOf("widgets", "authors", "custom", "toc")

private val TOP_LEVEL_KEYS = listOf("some_future_key", "cell_toolbar", "custom_top")

private val NESTED_KEYS = listOf("state", "name", "version")
