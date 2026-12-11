package com.jupydroid.app.data.space

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **A faked hard link is one entry in the guest's listing, and a tree that holds one copies.**
 *
 * Android's sepolicy refuses `link()` in app-private storage, so `--link2symlink` replaces each
 * link with a symlink to a file the extension keeps. Where that file lives decides what a person
 * and a tool see: beside the link it is a second entry the guest lists and cannot hard link again
 * (`cp: can't create 'd2/.l2s.f0001': Operation not permitted`), and under the Space's one
 * `PROOT_L2S_DIR` it is out of the guest's way
 * (`tools/proot/patches/link2symlink-l2s-dir.patch`).
 *
 * In the app process, where the seccomp filter applies - see [runInSpace] for why `run-as` would
 * answer a different question. `Assume`-skipped where no rootfs ships.
 */
@RunWith(AndroidJUnit4::class)
class Link2SymlinkDeviceTest {
  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    check(privateImage) { "link-probe's image did not land" }
  }

  /**
   * One ordered script in one process, so each later line reads the state the earlier one left and
   * a failure carries the whole transcript. The Space's own root is the guest's `/`, so the
   * directory the extension created is `/.l2s` there and `privateRoot.dir/.l2s` here.
   */
  @Test(timeout = 300_000)
  fun aMemberIsOneEntryAndATreeHoldingOneCopies() {
    val transcript = guest(GUEST_SCRIPT.trimIndent())

    assertEquals("the Space's own transcript does not hold:\n${transcript.output}", 0, transcript.exitCode)
    assertEquals(
      "two names, a copy of them, the content read once and the count of both:\n${transcript.output}",
      listOf("--- d", "f", "g", "--- d2", "f", "g", "--- read", "hi", "4"),
      linesOf(transcript),
    )
    assertTheBackingStoreIsOneDirectory()
  }

  /**
   * The guest's two names are all its own directory holds, and the Space's one `.l2s` holds the
   * group they share: an intermediate and a final whose name carries the count of all four links.
   */
  private fun assertTheBackingStoreIsOneDirectory() {
    val members = namesIn(File(SpaceDirs(privateRoot.dir).workspace, "d"))

    assertEquals("the guest's directory gained the file behind its link: $members", listOf("f", "g"), members)
    val backing = namesIn(File(privateRoot.dir, LINK2SYMLINK_DIR))
    assertEquals("the Space's one directory holds one intermediate and one final: $backing", 2, backing.size)
    assertTrue("the final's name does not carry the group's four links: $backing", backing.any { it.endsWith(".0004") })
  }

  private fun guest(script: String): SpaceProcessRun = runInSpace(SPACE_SHELL, "-c", script, runtime = runtime)

  private fun linesOf(run: SpaceProcessRun): List<String> {
    val output = run.output
    val trimmed = output.trim()
    return trimmed.lines()
  }

  private fun namesIn(directory: File): List<String> {
    val listed = directory.listFiles()
    val files = listed.orEmpty()
    val names = files.map { it.name }
    return names.sorted()
  }

  private companion object {
    /** `set -e`: a step that fails stops the script and the exit code says so. */
    const val GUEST_SCRIPT = """
      set -e
      mkdir -p d
      echo hi > d/f
      ln d/f d/g
      echo --- d
      ls -A d
      cp -al d d2
      echo --- d2
      ls -A d2
      echo --- read
      cat d2/g
      stat -c %h d/g
    """

    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A Space this test owns: a link mutates its rootfs, which no other suite should read. */
    val privateRoot by lazy { PrivateRootUnderTest(context, "link-probe") }

    val runtime: SpaceRuntime by lazy {
      SpaceDirs(privateRoot.dir).ensure()
      SpaceRuntime(privateRoot.dir, File(privateRoot.nativeDir), androidDnsServerSource(context))
    }

    /** The image, extracted once for the class - 407 MB, so not per method. */
    val privateImage: Boolean by lazy {
      privateRoot.extract()
      privateRoot.prepareForProot()
      true
    }

    @JvmStatic
    @AfterClass
    fun removeTheProbeSpace() {
      runCatching { privateRoot.delete() }
    }
  }
}
