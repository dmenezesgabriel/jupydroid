package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What ships under `assets/space-tools` is exactly what a Space opens at runtime.
 *
 * The APK is the user's download, so a script only a host test runs is weight in it. The set below
 * is every asset the runtime reads by name - [JupydroidProotShim], [JupydroidDockerFront],
 * [JupydroidEnvHelper], [JupydroidProjectEnv] and [JupydroidKernelProvisioner] - so a new file has
 * to be opened by one of them before it can ship.
 *
 * ```
 * ./gradlew :app:testDebugUnitTest --tests '*ShippedSpaceToolsTest'
 * ```
 */
class ShippedSpaceToolsTest {
  private val toolsDirectory = File("src/main/assets/space-tools")

  @Test
  fun theDirectoryHoldsOnlyTheScriptsTheSpaceOpens() {
    val names = mutableSetOf<String>()
    val entries = toolsDirectory.listFiles()
    for (entry in entries.orEmpty()) {
      if (entry.isFile) names.add(entry.name)
    }

    assertEquals(RUNTIME_SCRIPTS, names)
  }

  @Test
  fun noTestOrConfigFileShipsUnderIt() {
    val offenders = mutableListOf<String>()
    val walked = toolsDirectory.walk()
    for (entry in walked.filter { it.isFile }) {
      val name = relativeName(entry)
      if (name.endsWith("_test.py") || name.endsWith(".toml")) offenders.add(name)
    }

    assertTrue("test or config material would ship: $offenders", offenders.isEmpty())
  }

  private fun relativeName(file: File): String {
    val relative = file.relativeTo(toolsDirectory)
    return relative.invariantSeparatorsPath
  }

  private companion object {
    /** Every file the runtime opens from `assets/space-tools`, by name. */
    val RUNTIME_SCRIPTS = setOf(
      "docker.py",
      "docker_pd.py",
      "jupydroid-env.sh",
      "jupydroid_kernel_provisioner.METADATA.txt",
      "jupydroid_kernel_provisioner.entry_points.txt",
      "jupydroid_kernel_provisioner.py",
      "jupydroid_kernel_zygote.py",
      "jupydroid_proot.py",
      "pip-hint.sh",
      "project-env.sh",
      "project-env.zsh",
    )
  }
}
