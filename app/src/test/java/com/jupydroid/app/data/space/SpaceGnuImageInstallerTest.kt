package com.jupydroid.app.data.space

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class SpaceGnuImageInstallerTest {
  @get:Rule val tempFolder = TemporaryFolder()

  /**
   * The payload lands once, in the device-shared store beside the Spaces (`spaces/.gnu`), not
   * inside any Space: the Space keeps only placeholder entries the proot binds sit over, so a
   * second Space starting pays no extract and no 172 MB copy.
   */
  @Test
  fun ensureInstalled_extractsTheSharedStoreOnceAndBindsEachSpaceOverPlaceholders() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val spaceOne = File(spaces, "space-1").apply { mkdirs() }
    val spaceTwo = File(spaces, "space-2").apply { mkdirs() }
    val installer = SpaceGnuImageInstaller(archive = { payload().inputStream() }, bundledVersion = 2)

    val first = installer.ensureInstalled(spaceOne)
    val second = installer.ensureInstalled(spaceTwo)

    assertEquals(3, first)
    assertEquals(0, second)
    assertSharedStore(SpaceGnuStore.inSpaces(spaces))
    listOf(spaceOne, spaceTwo).forEach { assertPlaceholders(it) }
  }

  private fun assertSharedStore(store: SpaceGnuStore) {
    assertEquals("elf", File(store.directory, "opt/gnu/python/bin/python3.12").readText())
    assertEquals("libc", File(store.directory, "usr/lib/aarch64-linux-gnu/libc.so.6").readText())
    assertEquals("ld", File(store.directory, "lib/ld-linux-aarch64.so.1").readText())
    assertEquals("2", File(store.directory, ".jupydroid/gnu-version").readText())
  }

  private fun assertPlaceholders(space: File) {
    assertTrue(File(space, "opt/gnu/python/pip.conf").isFile)
    assertFalse(
      "the payload must not be copied into ${space.name}",
      File(space, "opt/gnu/python/bin/python3.12").exists(),
    )
    assertTrue(File(space, "usr/lib/aarch64-linux-gnu").isDirectory)
    assertEquals(0L, File(space, "lib/ld-linux-aarch64.so.1").length())
    assertEquals("2", File(space, ".jupydroid/gnu-version").readText())
  }

  /** A store that already carries this payload is current: the archive is never even opened. */
  @Test
  fun ensureInstalled_leavesACurrentSharedStoreUntouched() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, "opt/gnu/python/bin/python3.12").apply {
      parentFile?.mkdirs()
      writeText("elf")
    }
    File(store.directory, ".jupydroid").mkdirs()
    File(store.directory, ".jupydroid/gnu-version").writeText("2")

    val written = SpaceGnuImageInstaller(
      archive = { error("the archive must not open for an installed payload") },
      bundledVersion = 2,
    ).ensureInstalled(space)

    assertEquals(0, written)
    assertEquals("elf", File(store.directory, "opt/gnu/python/bin/python3.12").readText())
  }

  /**
   * The interpreter is deep in the payload, so the stamp alone cannot tell a half extract from
   * a whole one: a current stamp with the interpreter missing still re-extracts.
   */
  @Test
  fun ensureInstalled_reExtractsWhenTheSharedInterpreterIsMissing() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, ".jupydroid").mkdirs()
    File(store.directory, ".jupydroid/gnu-version").writeText("2")

    val written = SpaceGnuImageInstaller(
      archive = { payload().inputStream() },
      bundledVersion = 2,
    ).ensureInstalled(space)

    assertEquals(3, written)
    assertTrue(File(store.directory, "opt/gnu/python/bin/python3.12").isFile)
  }

  /**
   * A store version bump replaces the store whole: a file only the old payload had must not
   * linger beside the new one.
   */
  @Test
  fun ensureInstalled_onAVersionBumpReplacesTheSharedStore() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    val store = seedStaleStore(spaces)

    val written = SpaceGnuImageInstaller(archive = { payload().inputStream() }, bundledVersion = 2)
      .ensureInstalled(space)

    assertEquals(3, written)
    assertFalse(
      "a file only the old payload had must not survive the bump",
      File(store.directory, "opt/gnu/old-only").exists(),
    )
    assertSharedStore(store)
  }

  private fun seedStaleStore(spaces: File): SpaceGnuStore {
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, "opt/gnu/old-only/stale.so").apply {
      parentFile?.mkdirs()
      writeText("stale")
    }
    File(store.directory, "opt/gnu/python/bin/python3.12").apply {
      parentFile?.mkdirs()
      writeText("old")
    }
    File(store.directory, ".jupydroid/gnu-version").apply {
      parentFile?.mkdirs()
      writeText("1")
    }
    return store
  }

  /**
   * A Space installed before the shared store carries the payload inside its own root. Migrating
   * it drops those bytes and leaves the placeholder entries the binds sit over, keeps the
   * Space's own state (here its edited pip.conf, its home and pkgs), and stamps the version.
   */
  @Test
  fun ensureInstalled_migratesAnExistingSpacesLocalPayloadAndKeepsItsOwnState() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    seedOldPayload(space)
    File(space, "pkgs").mkdirs()
    File(space, "pkgs/user-package").writeText("the Space's own")
    File(space, "home/jupydroid").mkdirs()
    File(space, "home/jupydroid/notes.md").writeText("# Thesis")

    val written = SpaceGnuImageInstaller(archive = { payload().inputStream() }, bundledVersion = 2)
      .ensureInstalled(space)

    assertEquals(3, written)
    assertFalse("the local interpreter must be freed", File(space, "opt/gnu/python/bin/python3.12").exists())
    assertFalse("a file only the old payload had must not survive", File(space, "opt/gnu/old-only").exists())
    assertFalse("the local glibc libs must be freed", File(space, "usr/lib/aarch64-linux-gnu/libc.so.6").exists())
    assertEquals("the loader placeholder is empty", 0L, File(space, "lib/ld-linux-aarch64.so.1").length())
    assertTrue(File(space, "usr/lib/aarch64-linux-gnu").isDirectory)
    assertMigratedState(space)
  }

  private fun assertMigratedState(space: File) {
    assertEquals("musl stays", File(space, "lib/libc.musl-aarch64.so.1").readText())
    assertEquals("the Space's own", File(space, "pkgs/user-package").readText())
    assertEquals("# Thesis", File(space, "home/jupydroid/notes.md").readText())
    assertEquals(
      "[global]\nindex-url = https://mirror.example/simple\n",
      File(space, GnuPipConfig.PIP_CONF_PATH).readText(),
    )
    assertEquals("2", File(space, ".jupydroid/gnu-version").readText())
  }

  /** A second migration of an already-migrated Space changes nothing in its placeholder tree. */
  @Test
  fun ensureInstalled_isIdempotentOnAnAlreadyMigratedSpace() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    val installer = SpaceGnuImageInstaller(archive = { payload().inputStream() }, bundledVersion = 2)
    installer.ensureInstalled(space)
    val placeholder = File(space, "opt/gnu/python/pip.conf")

    val written = installer.ensureInstalled(space)

    assertEquals(0, written)
    assertEquals(0L, placeholder.length())
    assertTrue(placeholder.isFile)
  }

  /** Two Spaces starting at once open the archive once; the lock around the store installs it once. */
  @Suppress("InjectDispatcher") // Two real threads must race on the shared store's lock.
  @Test
  fun ensureInstalled_extractsTheSharedStoreOnceAcrossConcurrentStarts() = runBlocking {
    val spaces = tempFolder.newFolder("spaces")
    val spaceOne = File(spaces, "space-1").apply { mkdirs() }
    val spaceTwo = File(spaces, "space-2").apply { mkdirs() }
    val opens = AtomicInteger()
    val archive = {
      opens.incrementAndGet()
      Thread.sleep(100)
      payload().inputStream()
    }
    val installer = SpaceGnuImageInstaller(archive = archive, bundledVersion = 2)

    val written = listOf(
      async(Dispatchers.Default) { installer.ensureInstalled(spaceOne) },
      async(Dispatchers.Default) { installer.ensureInstalled(spaceTwo) },
    ).awaitAll()

    assertEquals(1, opens.get())
    assertTrue(written.toString(), written.sum() == 3)
  }

  /** What a version-0 payload left behind, including a Space-edited pip.conf, plus the musl loader. */
  private fun seedOldPayload(space: File) {
    File(space, "opt/gnu/old-only").mkdirs()
    File(space, "opt/gnu/old-only/stale.so").writeText("stale")
    File(space, "opt/gnu/python/bin").mkdirs()
    File(space, "opt/gnu/python/bin/python3.12").writeText("old")
    File(space, "opt/gnu/python/pip.conf").writeText("[global]\nindex-url = https://mirror.example/simple\n")
    File(space, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(space, "usr/lib/aarch64-linux-gnu/libc.so.6").writeText("old-libc")
    File(space, "lib").mkdirs()
    File(space, "lib/ld-linux-aarch64.so.1").writeText("old-ld")
    File(space, "lib/libc.musl-aarch64.so.1").writeText("musl stays")
    File(space, ".jupydroid").mkdirs()
    File(space, ".jupydroid/gnu-version").writeText("0")
  }

  private fun payload(): ByteArray = tarZst {
    file("opt/gnu/python/bin/python3.12", "elf")
    file("usr/lib/aarch64-linux-gnu/libc.so.6", "libc")
    file("lib/ld-linux-aarch64.so.1", "ld")
  }
}
