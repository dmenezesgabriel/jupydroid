package com.jupydroid.app.data.space

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * What the four `SpaceRuntime` suites share: the two runtimes - the image's own `base`, and one
 * Space - over a temporary rootfs whose shims a test plants by name.
 *
 * A base class rather than copied helpers because what is shared is stateful: the temporary folder
 * every planted library lives in, and the two [SpaceRuntime] instances the paths are stated against.
 */
open class SpaceRuntimeFixture {
  @get:Rule val tempFolder = TemporaryFolder()

  internal val nativeDir = File("/data/app/abc==/lib/arm64")
  internal val baseDir = File("/data/data/com.jupydroid.app/files/spaces/base")
  internal val runtime = SpaceRuntime(spaceDir = baseDir, nativeLibraryDir = nativeDir)

  internal val spaceDir = File("/data/data/com.jupydroid.app/files/spaces/space-1")
  internal val userSpaceRuntime = SpaceRuntime(spaceDir = spaceDir, nativeLibraryDir = nativeDir)

  internal fun rootOf(command: List<String>): String = command[command.indexOf("-r") + 1]

  internal fun spaceWithHandler(): File = spaceWith("lib/libsigsys_report.so")

  /** A Space whose `usr/share` carries a kernelspec [name] running [interpreter]. */
  internal fun spaceWithKernel(name: String, interpreter: String): File {
    val space = spaceWith("lib/libsigsys_report.so")
    val kernels = File(space, "usr/share/jupyter/kernels/$name")
    kernels.mkdirs()
    val spec = File(kernels, "kernel.json")
    spec.writeText("{\"argv\":[\"$interpreter\",\"-m\",\"jupydroid_kernel\"]}")
    return space
  }

  internal fun spaceWith(library: String): File = tempFolder.newFolder().apply {
    File(this, library).apply { parentFile!!.mkdirs() }.writeText("ELF")
  }
}
