package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class BaseSpaceInstallerTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun install_unpacksTheRootfsAndStampsTheVersion() = runTest {
    val installer = installer(version = 1)

    val installed = installer.installIfNeeded()

    assertEquals("print(1)\n", File(installed.baseDir, "usr/bin/python3.11").readText())
    assertTrue(installed.freshlyInstalled)
    assertEquals(1, installed.version)
  }

  @Test
  fun install_isANoOpWhenTheStampedVersionMatches() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    File(baseDir, "usr/bin/python3.11").writeText("edited by the user")

    val second = installer(version = 1, baseDir = baseDir).installIfNeeded()

    assertFalse(second.freshlyInstalled)
    assertEquals("edited by the user", File(baseDir, "usr/bin/python3.11").readText())
  }

  @Test
  fun install_reinstallsWhenTheBundledVersionIsNewer() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    File(baseDir, "usr/bin/python3.11").writeText("stale")

    val upgraded = installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertTrue(upgraded.freshlyInstalled)
    assertEquals("print(1)\n", File(baseDir, "usr/bin/python3.11").readText())
  }

  /**
   * Under proot the image runs as built (ADR-0073), so the installer leaves its files alone: the
   * interpreter is the image's ELF and the shell its own busybox applet, with nothing relinked into
   * `nativeLibraryDir`, a path proot would translate into the root, where it does not exist.
   */
  @Test
  fun install_leavesTheImagesOwnInterpreterAndShellInPlace() = runTest {
    val installed = installer(version = 1).installIfNeeded()

    assertFalse(Files.isSymbolicLink(File(installed.baseDir, "usr/bin/python3.12").toPath()))
    assertEquals("/bin/busybox", Files.readSymbolicLink(File(installed.baseDir, "bin/sh").toPath()).toString())
  }

  @Test
  fun install_pointsTheKernelSpecAtTheGnuInterpreter() = runTest {
    val installed = installer(version = 1).installIfNeeded()

    val kernelJson = File(installed.baseDir, "usr/share/jupyter/kernels/python3/kernel.json").readText()
    assertTrue(kernelJson, "\"$GNU_INTERPRETER\"" in kernelJson)
  }

  /**
   * The proot command line binds the Space's `dev-shm` over guest `/dev/shm`, and `-b` fails on a
   * missing source - so an install leaves the writable dirs in place too, for the callers that
   * launch a process in base without a server start to `SpaceDirs.ensure()` first.
   */
  @Test
  fun install_leavesTheWritableDirsAProcessNeeds() = runTest {
    val installed = installer(version = 1).installIfNeeded()

    assertTrue(File(installed.baseDir, "dev-shm").isDirectory)
  }

  /** Base's server-less callers (`PythonRunner`) run pip with no server start to write it. */
  @Test
  fun install_writesBasesOwnPipConf() = runTest {
    val installed = installer(version = 1).installIfNeeded()

    assertTrue(File(installed.baseDir, "usr/pip.conf").isFile)
  }

  /** opencode's first start writes a config of its own, so the persona's must already be there. */
  @Test
  fun install_writesBasesOwnOpencodeConfig() = runTest {
    val installed = installer(version = 1).installIfNeeded()

    assertTrue(File(installed.baseDir, "home/jupydroid/.config/opencode/opencode.json").isFile)
  }

  /**
   * An install from before proot relinked the image's own files into `nativeLibraryDir`. The
   * re-extract a version bump triggers replaces every one of them the archive carries - the
   * interpreter here - because the extractor replaces an entry rather than writing through it.
   */
  @Test
  fun install_restoresTheImagesInterpreterOverALinkAnOlderInstallLeft() = runTest {
    val baseDir = tempFolder.newFolder("base")
    linkInto(baseDir, "usr/bin/python3.12", "/data/app/~~old==/lib/arm64/libpython3.so")

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertEquals("ELF", File(baseDir, "usr/bin/python3.12").readText())
  }

  /**
   * The console-script links that older install made in `usr/local/bin` are not in the archive, so
   * no re-extract replaces them: they are swept on every launch, and anything else in the
   * directory is not.
   */
  @Test
  fun install_sweepsTheConsoleScriptLinksAnOlderInstallLeft() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 2, baseDir = baseDir).installIfNeeded()
    val stale = linkInto(baseDir, "usr/local/bin/pip", "/data/app/~~old==/lib/arm64/libshebang.so")
    val users = File(baseDir, "usr/local/bin/mine").apply { writeText("#!/bin/sh\n") }

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertFalse("$stale survived the upgrade", Files.isSymbolicLink(stale.toPath()))
    assertTrue("$users was swept", users.isFile)
  }

  /**
   * An extract over the old tree replaced what both images carry and left what only the old one
   * did, so `tornado-6.5.7.dist-info` sat beside `tornado-6.6.dist-info` and `importlib.metadata`
   * reported the old version.
   */
  @Test
  fun install_leavesNothingOfTheOldImageWhenTheBundledVersionIsNewer() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val oldImagesOwn = File(baseDir, "usr/lib/python3.12/site-packages/tornado-6.5.7.dist-info/METADATA")
    oldImagesOwn.apply { parentFile!!.mkdirs() }.writeText("Version: 6.5.7\n")

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertFalse("$oldImagesOwn survived the upgrade", oldImagesOwn.exists())
  }

  /** What the Space made is not the image's: the workspace, what pip installed, the stamps, the config. */
  @Test
  fun install_keepsTheSpacesOwnStateAcrossAnUpgrade() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val kept = listOf(
      "home/jupydroid/Thesis.ipynb",
      "pkgs/lib/python3.12/site-packages/tabulate/__init__.py",
      ".jupydroid/notebooks-migrated",
      "config.json",
    ).map { keptEntry(baseDir, it) }
    kept.forEach { it.writeText("the Space's own") }

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    kept.forEach { assertEquals("$it", "the Space's own", it.readText()) }
  }

  /**
   * `--link2symlink` keeps the file behind every faked hard link in `.l2s` and leaves a link to it
   * wherever the guest wrote one, so a git object is the store's file and `.git/objects` holds the
   * link (`tools/proot/patches/link2symlink-l2s-dir.patch`). Deleting the store on a bump dangles
   * every file the user hard-linked, and the repository that made them stops reading.
   */
  @Test
  fun install_keepsTheHardLinkStoreSoALinkInHomeStillResolves() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val stored = keptEntry(baseDir, "$LINK2SYMLINK_DIR/.l2s.tmp_obj_abc").apply { writeText("committed") }
    val linked = keptEntry(baseDir, "home/jupydroid/.git/objects/13/e11")
    Files.createSymbolicLink(linked.toPath(), File("../../../../../$LINK2SYMLINK_DIR/.l2s.tmp_obj_abc").toPath())
    assertEquals("committed", linked.readText())

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertTrue("$stored was removed by the upgrade", stored.isFile)
    assertEquals("committed", linked.readText())
  }

  /**
   * The gnu kernel's `pip` installs into its own user base (ADR-0166), which is as much the
   * Space's as the musl `pkgs` beside it: a `duckdb` the notebook installed must survive the bump.
   */
  @Test
  fun install_keepsTheGnuInterpretersUserBase() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val installed = keptEntry(baseDir, "$SPACE_GNU_PKGS_DIR/lib/python3.12/site-packages/duckdb/__init__.py")
    installed.writeText("the gnu install")

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertEquals("the gnu install", installed.readText())
  }

  /**
   * `usr/local` is the FHS's local hierarchy, and the shipped image writes no file there - only the
   * four empty directories - so it is the Space's: a Chat harness's binary, an `npm -g` tree and a
   * program the user built survive a bump, and the image's own tree is replaced as before
   * (ADR-0231).
   */
  @Test
  fun install_keepsUsrLocalBecauseTheImageNeverWritesThere() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val opencode = keptEntry(baseDir, "usr/local/bin/opencode")
    opencode.writeText("the harness")
    val adapter = keptEntry(baseDir, "usr/local/lib/node_modules/@agentclientprotocol/claude-agent-acp/index.js")
    adapter.writeText("the adapter")

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertEquals("the harness", opencode.readText())
    assertEquals("the adapter", adapter.readText())
  }

  /**
   * `apk add` names a package in apk's own world, and a bump must remember it before the image's
   * tree - that file included - is deleted (ADR-0231).
   */
  @Test
  fun install_recordsThePackagesTheUserAddedBeforeItReplacesTheImage() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    appendUserPackage(baseDir, "tree")

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertEquals(setOf("tree"), pendingPackages(baseDir))
  }

  @Test
  fun install_writesNoPendingRecordWhenTheUserAddedNothing() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertTrue(pendingPackages(baseDir).isEmpty())
  }

  /**
   * A bump that dies after the delete must not lose what the user added: the record is taken
   * before [BaseSpaceInstaller] clears the image, and the retried start narrows it against the new
   * image's own world.
   */
  @Test
  fun install_keepsTheUsersPackagesThroughAnExtractThatFails() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    appendUserPackage(baseDir, "tree")
    val corrupt = BaseSpaceInstaller(
      archive = ArchiveSource { "not a zstd archive".byteInputStream() },
      baseDir = baseDir,
      bundledVersion = 2,
    )

    val failed = runCatching { corrupt.installIfNeeded() }
    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertTrue(failed.isFailure)
    assertEquals(setOf("tree"), pendingPackages(baseDir))
  }

  /**
   * A replacement interrupted after clearing the old image leaves a partial tree, but the old
   * stamp survives in `.jupydroid`. If the next start launches a build whose bundled version
   * equals that stale stamp (a rollback, or installing the previous update again), the stamp alone
   * would call the partial tree installed; the in-progress marker must make it re-extract.
   */
  @Test
  fun install_retriesAfterAnExtractFailsPartwayEvenWhenTheStaleStampMatchesTheNextStart() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 2, baseDir = baseDir).installIfNeeded()
    File(baseDir, "usr/bin/python3.11").writeText("stale")
    val corrupt = BaseSpaceInstaller(
      archive = ArchiveSource { "not a zstd archive".byteInputStream() },
      baseDir = baseDir,
      bundledVersion = 1,
    )

    val failed = runCatching { corrupt.installIfNeeded() }

    assertTrue(failed.isFailure)
    assertFalse(
      "a half-replaced image must not read as installed",
      installer(version = 2, baseDir = baseDir).isInstalled(),
    )
    val recovered = installer(version = 2, baseDir = baseDir).installIfNeeded()
    assertTrue(recovered.freshlyInstalled)
    assertEquals("print(1)\n", File(baseDir, "usr/bin/python3.11").readText())
  }

  /**
   * A clear that dies partway (here a directory that refuses deletion) leaves the old stamp and a
   * partial tree; the marker written before the clear makes the next start finish the replacement
   * even when the old stamp equals its bundled version, and no user has to touch a stamp by hand.
   */
  @Test
  fun install_retriesAfterClearingTheOldImageFailsPartwayEvenWhenTheStaleStampMatches() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 2, baseDir = baseDir).installIfNeeded()
    File(baseDir, "usr/bin/python3.11").writeText("stale")
    val locked = lockEntry(baseDir)
    val failed = runCatching { installer(version = 1, baseDir = baseDir).installIfNeeded() }
    Files.setPosixFilePermissions(locked.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))

    assertTrue(failed.isFailure)
    assertFalse(
      "a half-cleared image must not read as installed",
      installer(version = 2, baseDir = baseDir).isInstalled(),
    )
    val recovered = installer(version = 2, baseDir = baseDir).installIfNeeded()
    assertTrue(recovered.freshlyInstalled)
    assertEquals("print(1)\n", File(baseDir, "usr/bin/python3.11").readText())
    assertFalse("the partial entry must be cleared", locked.exists())
  }

  /** A directory whose child cannot be deleted until the returned directory is unlocked. */
  private fun lockEntry(baseDir: File): File {
    val locked = File(baseDir, "locked")
    locked.mkdirs()
    File(locked, "stuck").writeText("cannot delete me")
    Files.setPosixFilePermissions(locked.toPath(), PosixFilePermissions.fromString("r-xr-xr-x"))
    return locked
  }

  /** What the Space's own record says apk must re-add, read through the module's own question. */
  private suspend fun pendingPackages(baseDir: File): Set<String> {
    val pending = ApkWorldRecord().pending(baseDir)
    return pending.names
  }

  /** What `apk add tree` does to the world a later bump reads. */
  private fun appendUserPackage(baseDir: File, name: String) {
    File(baseDir, "etc/apk/world").appendText("$name\n")
  }

  /** A file the Space owns, planted under [baseDir] so an upgrade can be shown to keep it. */
  private fun keptEntry(baseDir: File, path: String): File {
    val file = File(baseDir, path)
    file.parentFile!!.mkdirs()
    return file
  }

  /** A link in the old image is unlinked, never walked: its target can be the workspace or shared storage. */
  @Test
  fun install_unlinksALinkInTheOldImageWithoutReachingItsTarget() = runTest {
    val baseDir = tempFolder.newFolder("base")
    installer(version = 1, baseDir = baseDir).installIfNeeded()
    val outside = File(tempFolder.newFolder("shared"), "photo.jpg").apply { writeText("not the image's") }
    val link = linkInto(baseDir, "usr/share/shared", outside.parentFile!!.path)

    installer(version = 2, baseDir = baseDir).installIfNeeded()

    assertFalse("$link survived the upgrade", Files.isSymbolicLink(link.toPath()))
    assertEquals("not the image's", outside.readText())
  }

  /** Base's directory exists before its image does - the notebook migration writes into it first. */
  @Test
  fun isInstalled_onlyOnceTheBundledVersionIsStamped() = runTest {
    val baseDir = tempFolder.newFolder("base")
    File(baseDir, ".jupydroid").mkdirs()
    assertFalse(installer(version = 1, baseDir = baseDir).isInstalled())

    installer(version = 1, baseDir = baseDir).installIfNeeded()
    assertTrue(installer(version = 1, baseDir = baseDir).isInstalled())
    assertFalse(installer(version = 2, baseDir = baseDir).isInstalled())
  }

  private fun linkInto(baseDir: File, relative: String, target: String): File = File(baseDir, relative).apply {
    parentFile!!.mkdirs()
    Files.createSymbolicLink(toPath(), File(target).toPath())
  }

  private fun installer(version: Int, baseDir: File = tempFolder.newFolder("base-$version-${System.nanoTime()}")) =
    BaseSpaceInstaller(
      archive = { rootfsArchive().inputStream() },
      baseDir = baseDir,
      bundledVersion = version,
    )

  /** Stands in for the real rootfs: the same shapes - a file, busybox and its applet, python's links. */
  private fun rootfsArchive(): ByteArray {
    val bytes = ByteArrayOutputStream()
    TarArchiveOutputStream(ZstdCompressorOutputStream(bytes)).use { tar ->
      tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
      tar.putArchiveEntry(TarArchiveEntry("usr/bin/"))
      tar.closeArchiveEntry()
      tar.putFile("usr/bin/python3.11", "print(1)\n")
      // The image's own busybox: one real ELF, and an applet link pointing absolutely at it.
      tar.putFile("bin/busybox", "ELF")
      tar.putSymlink("bin/sh", "/bin/busybox")
      // The image's own python, in the three shapes `tar -tzf` reports: one real ELF and two
      // relative links onto it.
      tar.putFile("usr/bin/python3.12", "ELF")
      tar.putSymlink("usr/bin/python3", "python3.12")
      tar.putSymlink("usr/bin/python", "python3")
      tar.putFile("usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/opencode.json", "{}")
      // apk's own record of what the image asks for, which a replacement reads and narrows against.
      tar.putFile("etc/apk/world", "alpine-baselayout\nbusybox=1.37.0-r31\n")
    }
    return bytes.toByteArray()
  }

  private fun TarArchiveOutputStream.putFile(path: String, content: String) {
    val bytes = content.toByteArray()
    putArchiveEntry(TarArchiveEntry(path).apply { size = bytes.size.toLong() })
    write(bytes)
    closeArchiveEntry()
  }

  private fun TarArchiveOutputStream.putSymlink(path: String, target: String) {
    putArchiveEntry(TarArchiveEntry(path, TarArchiveEntry.LF_SYMLINK).apply { linkName = target })
    closeArchiveEntry()
  }
}
