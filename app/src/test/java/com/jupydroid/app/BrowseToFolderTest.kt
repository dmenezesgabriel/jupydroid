package com.jupydroid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A breadcrumb tap in the shell always browses the folder it names, and *which* half of the shell
 * makes that visible depends on the window: beside a document the browser has to be shown where it
 * stands, and in one window it is only ever the top entry, so it is brought forward rather than the
 * document popped (`packages/filebrowser/src/crumbs.ts:415`, `this._model.cd(destination)`).
 */
class BrowseToFolderTest {
  @Test
  fun everyBreadcrumbTapBrowsesTheFolderItNames() {
    val tapped = mutableListOf<String>()
    val browse = browsedBy(twoPane = true, onBrowse = { tapped += it })

    browse("notes/projects")

    assertEquals(listOf("notes/projects"), tapped)
  }

  @Test
  fun besideADocumentTheBrowserIsShownWhereItStands() {
    var shown = 0
    var broughtForward = 0
    val browse = browse(
      twoPane = true,
      onShowFiles = { shown++ },
      bringBrowserForward = { broughtForward++ },
    )

    browse("notes")

    assertEquals(1, shown)
    assertEquals(0, broughtForward)
  }

  @Test
  fun inOneWindowTheBrowserIsBroughtForward() {
    var shown = 0
    var broughtForward = 0
    val browse = browse(
      twoPane = false,
      onShowFiles = { shown++ },
      bringBrowserForward = { broughtForward++ },
    )

    browse("notes")

    assertEquals(0, shown)
    assertEquals(1, broughtForward)
  }

  private fun browse(
    twoPane: Boolean,
    onShowFiles: () -> Unit = {},
    bringBrowserForward: () -> Unit = {},
  ): (String) -> Unit = browseToFolder(
    twoPane = twoPane,
    onBrowse = {},
    onShowFiles = onShowFiles,
    bringBrowserForward = bringBrowserForward,
  )

  private fun browsedBy(twoPane: Boolean, onBrowse: (String) -> Unit): (String) -> Unit = browseToFolder(
    twoPane = twoPane,
    onBrowse = onBrowse,
    onShowFiles = {},
    bringBrowserForward = {},
  )
}
