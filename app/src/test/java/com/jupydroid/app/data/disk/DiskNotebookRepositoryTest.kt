package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.Notebook
import com.jupydroid.app.domain.model.StreamName
import com.jupydroid.app.mimeBundleOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class DiskNotebookRepositoryTest {
  @get:Rule val tempFolder = TemporaryFolder()

  /**
   * [com.jupydroid.app.domain.model.PreservedJson] is by design unequal across a round trip: a
   * notebook built in memory has none and one read from a file carries the file it came from.
   * Dropping it leaves the modelled fields, which is what these tests are about - the blob
   * itself is `NotebookRoundTripTest`'s subject.
   */
  private fun Notebook.withoutPreserved(): Notebook = copy(
    preserved = JsonObject(emptyMap()),
    cells = cells.map { it.copy(preserved = JsonObject(emptyMap())) },
  )

  private fun repository(): DiskNotebookRepository = DiskNotebookRepository(tempFolder.root)

  // The id *is* the file name now, suffix included - `Contents.IModel.path`.
  private fun notebookFile(id: String): File = File(tempFolder.root, id)

  /**
   * A created notebook's `kernelspec` carries `language` too, which `_updateSpec` writes
   * (`Notebook.withKernelSpec`) and [NotebookFile] does not model - so it is read the way the
   * repository reads it, ignoring what it does not model.
   */
  private val createdFileJson = Json { ignoreUnknownKeys = true }

  @Test
  fun createNotebook_writesNbformatFileThatRoundTrips() = runTest {
    val repository = repository()

    val created = repository.createNotebook(title = "Untitled", kernel = BASE_SPACE.kernels.single())

    assertTrue(notebookFile(created.id).exists())
    val decoded = createdFileJson.decodeFromString<NotebookFile>(notebookFile(created.id).readText())
    assertEquals(4, decoded.nbformat)
    assertEquals(5, decoded.nbformatMinor)
    assertEquals("python3", decoded.metadata.kernelspec?.name)
    assertTrue(decoded.cells.isEmpty())
    assertEquals(created.withoutPreserved(), repository.readNotebook(created.id).withoutPreserved())
  }

  /**
   * nbformat v4 requires `display_name` beside `name` in `metadata.kernelspec`, and the writer could
   * only supply `python3`'s. A notebook created for any other kernel was written without one, and
   * this repository then refused to read its own file.
   */
  @Test
  fun createNotebook_writesTheKernelsDisplayNameSoAnyKernelReadsBack() = runTest {
    val repository = repository()

    val created = repository.createNotebook("Thesis", KernelSpec("xpython", "Python 3.13 (XPython)", "python"))

    val decoded = createdFileJson.decodeFromString<NotebookFile>(notebookFile(created.id).readText())
    assertEquals("Python 3.13 (XPython)", decoded.metadata.kernelspec?.displayName)
    assertEquals("xpython", repository.readNotebook(created.id).kernelId)
  }

  @Test
  fun saveAndRead_roundTripsCodeAndMarkdownCells() = runTest {
    val repository = repository()
    val notebook =
      Notebook(
        // Title and id are the same string, and that is the invariant rather than a
        // coincidence: the name *is* the file, so a round trip through disk can only return the
        // name on disk. JupyterLab has the same shape - a path, with the name derived from it.
        id = "nb-1.ipynb",
        title = "nb-1.ipynb",
        kernelId = "python3",
        cells =
        listOf(
          Cell(id = "c1", kind = CellKind.CODE, source = "print(1)"),
          Cell(id = "c2", kind = CellKind.MARKDOWN, source = "# Title"),
        ),
      )

    repository.saveNotebook(notebook)

    assertEquals(notebook, repository.readNotebook("nb-1.ipynb").withoutPreserved())
    val decoded = Json.decodeFromString<NotebookFile>(notebookFile("nb-1.ipynb").readText())
    assertEquals(listOf("code", "markdown"), decoded.cells.map { it.cellType })
    assertEquals(listOf("print(1)", "# Title"), decoded.cells.map { it.source })
  }

  /**
   * Regression: toDomain/toFile dropped outputs and execution_count, so opening a notebook
   * another tool had run and saving it - a rename was enough - silently destroyed its
   * results. Someone else's work, lost without a message.
   */
  @Test
  fun saveAndRead_keepsCellOutputsAndExecutionCounts() = runTest {
    val repository = repository()
    val notebook = repository.createNotebook("With Outputs", BASE_SPACE.kernels.single())
    val ran = notebook.copy(
      cells = listOf(
        Cell(
          id = "c1",
          kind = CellKind.CODE,
          source = "print('hi')",
          outputs = listOf(CellOutput.Stream(StreamName.STDOUT, "hi\n")),
          executionCount = 4,
        ),
      ),
    )

    repository.saveNotebook(ran)
    val reread = repository.readNotebook(notebook.id)

    assertEquals(listOf(CellOutput.Stream(StreamName.STDOUT, "hi\n")), reread.cells.single().outputs)
    assertEquals(4, reread.cells.single().executionCount)
  }

  /**
   * A cell's colours are its SGR escapes, so a reopened notebook draws in colour only if ESC
   * survives the file. JSON cannot hold U+001B raw; it is written `\u001b`, as Jupyter writes it.
   */
  @Test
  fun saveAndRead_keepsTheEscapesThatColourAnOutput() = runTest {
    val repository = repository()
    val notebook = repository.createNotebook("Coloured", BASE_SPACE.kernels.single())
    val coloured = listOf(
      CellOutput.Stream(StreamName.STDOUT, "\u001b[31mred 42\u001b[0m\n"),
      CellOutput.ExecuteResult(mimeBundleOf("text/plain" to "\u001b[34mblue 12\u001b[0m"), 1),
      CellOutput.Error("ZeroDivisionError", "division by zero", listOf("\u001b[0;31mZeroDivisionError\u001b[0m")),
    )

    val cell = Cell(id = "c1", kind = CellKind.CODE, source = "", outputs = coloured)
    repository.saveNotebook(notebook.copy(cells = listOf(cell)))

    assertEquals(coloured, repository.readNotebook(notebook.id).cells.single().outputs)
    assertTrue(notebookFile(notebook.id).readText().contains("\"\\u001b[31mred 42\\u001b[0m\\n\""))
  }

  @Test
  fun readNotebook_missingFile_throwsMeaningfulError() = runTest {
    val repository = repository()

    try {
      repository.readNotebook("ghost.ipynb")
      fail("expected IllegalArgumentException")
    } catch (e: IllegalArgumentException) {
      assertTrue(e.message.orEmpty().contains("ghost"))
    }
  }

  @Test
  fun readNotebook_corruptFile_throwsMeaningfulError() = runTest {
    val repository = repository()
    notebookFile("broken.ipynb").writeText("{not json")

    try {
      repository.readNotebook("broken.ipynb")
      fail("expected IllegalArgumentException")
    } catch (e: IllegalArgumentException) {
      assertTrue(e.message.orEmpty().contains("broken"))
    }
  }

  /**
   * Regression: nbformat's source lines already end in newlines, and joining them with
   * another one put a blank line between every line of every notebook Jupyter wrote. It was
   * in every screenshot from the first disk-backed build on before anyone read one closely.
   */
  @Test
  fun readNotebook_doesNotDoubleTheNewlinesInAJupyterWrittenSource() = runTest {
    val repository = repository()
    notebookFile("jupyter.ipynb").writeText(
      """
      {"cells":[{"cell_type":"code","source":["import sys\n","print(sys.version)\n","x = 1"]}],
       "metadata":{},"nbformat":4,"nbformat_minor":5}
      """.trimIndent(),
    )

    val source = repository.readNotebook("jupyter.ipynb").cells.single().source

    assertEquals("import sys\nprint(sys.version)\nx = 1", source)
  }

  @Test
  fun readForeignNotebook_withArraySource_andUnknownKeys() = runTest {
    val repository = repository()
    notebookFile("foreign.ipynb").writeText(FOREIGN_NOTEBOOK_JSON)

    val notebook = repository.readNotebook("foreign.ipynb")

    assertEquals("foreign.ipynb", notebook.title)
    assertEquals("python3", notebook.kernelId)
    assertEquals(1, notebook.cells.size)
    assertEquals("print(\n1)", notebook.cells.single().source)
    assertEquals(CellKind.CODE, notebook.cells.single().kind)
  }

  /**
   * **`raw` used to be this test's example of an unknown type**, and that is exactly what was
   * fixed: a notebook holding one could not be opened at all, and `EditorViewModel` turned the
   * throw into a full-screen error message. The example is a genuinely unrecognised type now -
   * nbformat's `cell` union is `code | markdown | raw` and nothing else, so one of these does fail
   * `nbformat.validate` and refusing it is still right.
   */
  @Test
  fun readNotebook_unknownCellType_throwsMeaningfulError() = runTest {
    val repository = repository()
    notebookFile("odd.ipynb").writeText(UNKNOWN_CELL_TYPE_JSON)

    try {
      repository.readNotebook("odd.ipynb")
      fail("expected IllegalArgumentException")
    } catch (e: IllegalArgumentException) {
      assertTrue(e.message.orEmpty().contains("sql"))
    }
  }

  /** The notebook that used to open as an error screen. */
  @Test
  fun readNotebook_readsARawCell() = runTest {
    val repository = repository()
    notebookFile("raw.ipynb").writeText(RAW_CELL_JSON)

    val cell = repository.readNotebook("raw.ipynb").cells.single()

    assertEquals(CellKind.RAW, cell.kind)
    assertEquals("\\begin{equation}", cell.source)
  }

  /**
   * A6: `updated_at` used to live in `metadata.jupydroid` and nothing bumped it on save, so an
   * edited notebook kept the time it was created. Jupyter stores no such field - `last_modified`
   * is the file's mtime - so neither do we.
   *
   * The whole `jupydroid` namespace is gone: the title was the last thing in it, and the
   * title is now the file's name. A `.ipynb` this app writes is one any other tool would write.
   */
  @Test
  fun saveNotebook_writesNoMetadataOfItsOwn() = runTest {
    val repository = repository()

    repository.saveNotebook(notebook(id = "nb-1.ipynb"))

    val metadata = Json.parseToJsonElement(notebookFile("nb-1.ipynb").readText())
      .jsonObject.getValue("metadata").jsonObject
    assertEquals(false, metadata.containsKey("jupydroid"))
  }

  /**
   * A file written before the name became the file is named by its **file**, not by the title it
   * still carries.
   *
   * `metadata.jupydroid.title` is no longer read at all. Files like this one are renamed once by
   * `NotebookWorkspaceMigration` before they are ever shown, so nobody sees a notebook lose its
   * name. (When it was last written is no longer asked of this repository - that is the
   * workspace's `updatedAt`, and `DiskWorkspaceRepositoryTest` pins it to the mtime.)
   */
  @Test
  fun aFileWrittenBeforeTheNameWasTheFileIsNamedByItsFile() = runTest {
    notebookFile("legacy.ipynb").writeText(LEGACY_WITH_UPDATED_AT)

    val read = repository().readNotebook("legacy.ipynb")

    assertEquals("legacy.ipynb", read.title)
  }

  /**
   * A save replaces the file rather than rewriting it where it sits, so a kill mid-write leaves the
   * notebook before the save, never half of it (ADR-0089). A hard link taken first still names the
   * old inode, which is what tells the two apart: rewritten in place, the link would read the new
   * notebook too.
   */
  @Test
  fun saveNotebook_replacesTheFileRatherThanRewritingIt() = runTest {
    val repository = repository()
    repository.saveNotebook(notebook(id = "nb-1.ipynb"))
    val before = notebookFile("nb-1.ipynb").readText()
    val link = File(tempFolder.root, "taken-before-the-save")
    Files.createLink(link.toPath(), notebookFile("nb-1.ipynb").toPath())

    val cell = Cell(id = "c1", kind = CellKind.CODE, source = "value = 1", outputs = emptyList())
    repository.saveNotebook(notebook(id = "nb-1.ipynb").copy(cells = listOf(cell)))

    assertEquals(before, link.readText())
    assertTrue(notebookFile("nb-1.ipynb").readText() != before)
  }

  @Test
  fun saveNotebook_leavesNothingButTheNotebookBesideIt() = runTest {
    repository().saveNotebook(notebook(id = "nb-1.ipynb"))

    assertEquals(listOf("nb-1.ipynb"), tempFolder.root.list()?.toList())
  }

  /**
   * Legacy notebooks are moved into the workspace on a thread that is not drawing, so the first
   * read waits for that move: a read that beat it would answer "no notebook" for a file that is
   * about to arrive.
   */
  @Test
  fun theFirstReadWaitsForTheNotebooksToBeMovedIn() = runTest {
    val repository = DiskNotebookRepository(
      tempFolder.root,
      awaitPreparation = {
        DiskNotebookRepository(tempFolder.root).createNotebook("Notes", BASE_SPACE.kernels.single())
      },
    )

    val read = repository.readStampedNotebook("Notes.ipynb")
    val notebook = read.notebook

    assertEquals("Notes.ipynb", notebook.id)
  }

  /**
   * Building a notebook repository creates nothing: the root it reads is made by the write that
   * first needs it, so a launch that builds one does not touch the disk (ADR-0234).
   */
  @Test
  fun buildingItCreatesNothingOnDisk() {
    val missing = File(tempFolder.root, "not-yet")

    DiskNotebookRepository(missing)

    assertFalse(missing.exists())
  }

  private fun notebook(id: String): Notebook = Notebook(id = id, title = id, kernelId = "python3", cells = emptyList())

  companion object {
    /** As this app wrote them until 2026-08-07: the stored timestamp is stale by construction. */
    private val LEGACY_WITH_UPDATED_AT =
      """
      {
        "cells": [],
        "metadata": {
          "kernelspec": {"name": "python3", "display_name": "Python 3"},
          "jupydroid": {"title": "Legacy", "updated_at": "2020-01-01T00:00:00Z"}
        },
        "nbformat": 4,
        "nbformat_minor": 5
      }
      """.trimIndent()

    // Jupyter writes source as an array of lines and files often carry unknown keys.
    private val FOREIGN_NOTEBOOK_JSON =
      """
      {
        "cells": [
          {
            "cell_type": "code",
            "execution_count": 1,
            "metadata": {"collapsed": false},
            "outputs": [{"output_type": "stream", "name": "stdout", "text": ["1\n"]}],
            "source": ["print(\n", "1)"]
          }
        ],
        "metadata": {
          "kernelspec": {"name": "python3", "display_name": "Python 3", "language": "python"},
          "language_info": {"name": "python"}
        },
        "nbformat": 4,
        "nbformat_minor": 5
      }
      """.trimIndent()

    private val UNKNOWN_CELL_TYPE_JSON =
      """
      {
        "cells": [{"cell_type": "sql", "source": "x"}],
        "metadata": {},
        "nbformat": 4,
        "nbformat_minor": 5
      }
      """.trimIndent()

    private val RAW_CELL_JSON =
      """
      {
        "cells": [
          {
            "id": "raw-1",
            "cell_type": "raw",
            "source": "\\begin{equation}",
            "metadata": {"format": "text/latex"}
          }
        ],
        "metadata": {},
        "nbformat": 4,
        "nbformat_minor": 5
      }
      """.trimIndent()
  }
}
