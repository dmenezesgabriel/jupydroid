package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GnuPipConfigTest {
  @get:Rule val tempFolder = TemporaryFolder()

  /**
   * `.jupydroid/gnu-pip.conf` is the Space's own file, bound over the shared payload's
   * `/opt/gnu/python/pip.conf` (the gnu prefix's SITE config) so the kernel's `%pip` installs
   * into its own user base unflagged while the musl side keeps reading `usr/pip.conf`
   * (ADR-0166).
   */
  @Test
  fun ensure_makesTheGnuPipsOwnInstallsLandInTheGnuUserBase() {
    val spaceDir = tempFolder.newFolder("space")

    GnuPipConfig.ensure(spaceDir)

    assertEquals("[install]\nuser = true\n", File(spaceDir, GnuPipConfig.PIP_CONF_PATH).readText())
  }

  /** The file is the Space's own once written (ADR-0073): a start never overwrites a person's edit. */
  @Test
  fun ensure_leavesAPipConfAlreadyThereUntouched() {
    val spaceDir = tempFolder.newFolder("space")
    val edited = File(spaceDir, GnuPipConfig.PIP_CONF_PATH).apply {
      parentFile?.mkdirs()
      writeText("[global]\nindex-url = https://mirror.example/simple\n")
    }

    GnuPipConfig.ensure(spaceDir)

    assertEquals("[global]\nindex-url = https://mirror.example/simple\n", edited.readText())
  }

  /** A Space installed before the shared payload keeps its edited `opt/gnu/python/pip.conf`. */
  @Test
  fun ensure_migratesAnEditFromTheLegacyPayloadLocation() {
    val spaceDir = tempFolder.newFolder("space")
    val legacy = File(spaceDir, "opt/gnu/python/pip.conf").apply {
      parentFile?.mkdirs()
      writeText("[global]\nindex-url = https://mirror.example/simple\n")
    }

    GnuPipConfig.ensure(spaceDir)

    assertEquals(
      "[global]\nindex-url = https://mirror.example/simple\n",
      File(spaceDir, GnuPipConfig.PIP_CONF_PATH).readText(),
    )
    assertEquals("[global]\nindex-url = https://mirror.example/simple\n", legacy.readText())
  }
}
