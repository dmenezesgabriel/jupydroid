package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.linkTakenBeforeTheWrite
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SpaceKernelSpecTest {
  @get:Rule val tempFolder = TemporaryFolder()

  /**
   * The kernel is the gnu payload's own CPython, named inside the root the server runs under
   * (ADR-0073, ADR-0166): the server stays musl, and only the kernel is glibc so `%pip` gets
   * PyPI's manylinux wheels.
   */
  @Test
  fun install_pointsArgvAtTheGnuInterpreter() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    assertEquals(GNU_INTERPRETER, argv(baseDir).first())
  }

  /**
   * The kernel's environment is the glibc half of the refusal split (ADR-0166): no musl preload
   * may enter a glibc process, the tracer answers its seccomp traps with ENOSYS instead of
   * delivering SIGSYS, and its installs land in a user base of their own - a musl wheel's
   * `libc.musl` dependency must never load beside glibc's.
   */
  @Test
  fun install_givesTheKernelTheGlibcEnvironment() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    val env = kernelEnv(baseDir)
    assertEquals("", env["LD_PRELOAD"])
    assertEquals("1", env["PROOT_SIGSYS_ENOSYS"])
    assertEquals("/pkgs-gnu", env["PYTHONUSERBASE"])
    assertTrue(env.getValue("PATH"), env.getValue("PATH").startsWith("/pkgs-gnu/bin:"))
  }

  /**
   * Where the gnu payload carries its shm-sem interposer, the kernel's `LD_PRELOAD` names it:
   * glibc's `sem_open` publishes its name by `link()`, which Android denies, and its own
   * intra-libc call is not PLT-reachable - so `libshm_sem_shim.so` interposes `sem_open`
   * itself (tools/rootfs/gnu/shm_sem_shim.c). Where the payload lacks it, the variable is
   * emptied rather than dangling: glibc's loader warns on every exec over a missing preload.
   */
  @Test
  fun install_preloadsTheGnuShmSemShimWhereThePayloadCarriesIt() = runTest {
    val baseDir = tempFolder.newFolder("base")
    File(baseDir, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(baseDir, "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so").writeText("ELF")

    SpaceKernelSpec.install(baseDir)

    assertEquals("/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so", kernelEnv(baseDir)["LD_PRELOAD"])
  }

  @Test
  fun install_preloadsTheGnuShmSemShimFromTheSharedStore() = runTest {
    val spaces = tempFolder.newFolder("spaces")
    val baseDir = File(spaces, "base").apply { mkdirs() }
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so").apply {
      parentFile?.mkdirs()
      writeText("ELF")
    }

    SpaceKernelSpec.install(baseDir)

    assertEquals("/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so", kernelEnv(baseDir)["LD_PRELOAD"])
  }

  @Test
  fun installEnvironment_gnuInterpreterPreloadsTheShimWhereThePayloadCarriesIt() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    File(spaceDir, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(spaceDir, "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so").writeText("ELF")

    installStatsEnv(spaceDir, isGnu = true)

    assertEquals(
      "/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so",
      environmentKernelEnv(spaceDir, "stats")["LD_PRELOAD"],
    )
  }

  /** A kernel death with no traceback is the failure mode we refuse to ship. */
  @Test
  fun install_keepsFaulthandlerOnSoAKernelCrashIsNeverSilent() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    assertTrue(kernelJson(baseDir).readText().contains("PYTHONFAULTHANDLER"))
  }

  @Test
  fun install_launchesIpykernelWithTheConnectionFilePlaceholder() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    val argv = kernelJson(baseDir).readText()
    assertTrue(argv, argv.contains("jupydroid_kernel"))
    assertTrue(argv, argv.contains("{connection_file}"))
  }

  /** The default kernelspec names the zygote provisioner the Space's site-packages carries. */
  @Test
  fun install_namesTheZygoteProvisioner() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    val metadata = Json.parseToJsonElement(kernelJson(baseDir).readText()).jsonObject
      .getValue("metadata").jsonObject
    val debugger = metadata.getValue("debugger")
    val debuggerPrimitive = debugger.jsonPrimitive
    assertEquals("true", debuggerPrimitive.content)
    val provisionerValue = metadata.getValue("kernel_provisioner")
    val provisioner = provisionerValue.jsonObject
    val provisionerName = provisioner.getValue("provisioner_name")
    val provisionerNamePrimitive = provisionerName.jsonPrimitive
    assertEquals("jupydroid-zygote", provisionerNamePrimitive.content)
  }

  /** A registered environment's spec stays on the stock provisioner: its `-c` launch cannot fork. */
  @Test
  fun installEnvironment_keepsTheStockProvisioner() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    installStatsEnv(spaceDir, isGnu = true)

    val spec = environmentSpecJson(spaceDir, "stats")
    val metadataValue = spec.getValue("metadata")
    val metadata = metadataValue.jsonObject
    assertEquals(setOf("debugger"), metadata.keys)
  }

  /** `<sys.prefix>/share/jupyter`, the kernels directory the image's own Jupyter searches. */
  @Test
  fun install_writesWhereJupyterActuallySearches() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    assertTrue(File(baseDir, "usr/share/jupyter/kernels/python3/kernel.json").isFile)
  }

  /**
   * Tells "the request never reached the kernel" from "the kernel received it and never
   * replied" - two causes with two different fixes, and no sighting of the execution stall
   * has ever been able to tell them apart.
   *
   * `--log-level` is traitlets' own alias for `Application.log_level`
   * (`traitlets/config/application.py`, `aliases = {"log-level": "Application.log_level"}`), and
   * at DEBUG `dispatch_shell` logs `*** MESSAGE TYPE:%s***` for every message it dispatches
   * (`ipykernel/kernelbase.py:455`) - on the shell channel, which is the one that stalls.
   *
   * Asserted on the parsed `argv` rather than on the file's text: a flag that landed in
   * `display_name` would satisfy a substring and configure nothing.
   */
  @Test
  fun install_asksTheKernelToReportEveryShellMessageItDispatches() = runTest {
    val baseDir = tempFolder.newFolder("base")

    SpaceKernelSpec.install(baseDir)

    val argv = argv(baseDir)
    assertTrue(argv.toString(), argv.contains("--log-level=DEBUG"))
  }

  /**
   * The env's interpreter runs the image's kernel module by path. A venv cannot import it - it is in
   * the system site-packages - and `run_path` adds nothing to `sys.path`, where running the file as a
   * script would put that whole directory on it and every system package with it.
   */
  @Test
  fun installEnvironment_runsTheImagesKernelModuleUnderTheEnvironmentsInterpreter() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    installStatsEnv(spaceDir, isGnu = false)

    val spec = environmentSpecJson(spaceDir, "stats")
    assertEquals(
      listOf(
        "/home/jupydroid/envs/stats/bin/python",
        "-c",
        "import runpy; runpy.run_path('/usr/lib/python3.12/site-packages/jupydroid_kernel.py', run_name='__main__')",
        "-f",
        "{connection_file}",
        "--log-level=DEBUG",
      ),
      spec.getValue("argv").jsonArray.map { it.jsonPrimitive.content },
    )
    assertEquals("Python (stats)", spec.getValue("display_name").jsonPrimitive.content)
    assertTrue(spec.toString(), spec.toString().contains("PYTHONFAULTHANDLER"))
  }

  /**
   * A glibc environment's kernel gets the same environment the default kernel does - the
   * glibc half of the refusal split (ADR-0166): no musl preload may enter it, the tracer
   * answers its seccomp traps with ENOSYS rather than delivering a SIGSYS glibc's threads
   * cannot survive, and a stray install stays out of the musl user base.
   */
  @Test
  fun installEnvironment_gnuInterpreterGetsTheGlibcEnvironment() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    installStatsEnv(spaceDir, isGnu = true)

    val env = environmentKernelEnv(spaceDir, "stats")
    assertEquals("", env["LD_PRELOAD"])
    assertEquals("1", env["PROOT_SIGSYS_ENOSYS"])
    assertEquals("/pkgs-gnu", env["PYTHONUSERBASE"])
    assertTrue(env.getValue("PATH"), env.getValue("PATH").startsWith("/pkgs-gnu/bin:"))
  }

  /** A musl environment's kernel keeps the server's own environment - the map every spec had. */
  @Test
  fun installEnvironment_muslInterpreterKeepsTheServerEnvironment() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    installStatsEnv(spaceDir, isGnu = false)

    assertEquals(mapOf("PYTHONFAULTHANDLER" to "1"), environmentKernelEnv(spaceDir, "stats"))
  }

  /**
   * The spec is written on every launch, so the write that matters is the one over a spec already
   * there: it replaces the file whole, and a kill mid-write leaves the old spec rather than half of
   * one, which would leave the Space with no kernel to start (ADR-0089).
   */
  @Test
  fun install_replacesTheSpecRatherThanRewritingIt() = runTest {
    val baseDir = tempFolder.newFolder("base")
    kernelJson(baseDir).apply { parentFile?.mkdirs() }.writeText("""{"argv":["python"]}""")
    val taken = kernelJson(baseDir).linkTakenBeforeTheWrite(tempFolder.root)

    SpaceKernelSpec.install(baseDir)

    assertEquals("""{"argv":["python"]}""", taken.readText())
  }

  /** A registered environment's spec is replaced whole too: half of one loses that kernel (ADR-0089). */
  @Test
  fun installEnvironment_replacesTheSpecRatherThanRewritingIt() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    installStatsEnv(spaceDir, isGnu = false)
    val taken = File(spaceDir, "usr/local/share/jupyter/kernels/stats/kernel.json")
      .linkTakenBeforeTheWrite(tempFolder.root)
    val before = taken.readText()

    installStatsEnv(spaceDir, isGnu = false, displayName = "Stats")

    assertEquals(before, taken.readText())
  }

  private suspend fun installStatsEnv(spaceDir: File, isGnu: Boolean, displayName: String = "Python (stats)") {
    SpaceKernelSpec.installEnvironment(
      spaceDir,
      EnvironmentKernelSpec(
        name = "stats",
        interpreter = "/home/jupydroid/envs/stats/bin/python",
        displayName = displayName,
        isGnu = isGnu,
      ),
    )
  }

  private fun argv(baseDir: File): List<String> = Json.parseToJsonElement(kernelJson(baseDir).readText())
    .jsonObject.getValue("argv").jsonArray.map { it.jsonPrimitive.content }

  private fun kernelEnv(baseDir: File): Map<String, String> = envOf(kernelJson(baseDir))

  private fun environmentKernelEnv(spaceDir: File, name: String): Map<String, String> =
    envOf(File(spaceDir, "usr/local/share/jupyter/kernels/$name/kernel.json"))

  private fun environmentSpecJson(spaceDir: File, name: String) = Json.parseToJsonElement(
    File(spaceDir, "usr/local/share/jupyter/kernels/$name/kernel.json").readText(),
  ).jsonObject

  private fun envOf(kernelJson: File): Map<String, String> = Json.parseToJsonElement(kernelJson.readText())
    .jsonObject.getValue("env").jsonObject.mapValues { it.value.jsonPrimitive.content }

  private fun kernelJson(baseDir: File) = File(baseDir, "usr/share/jupyter/kernels/python3/kernel.json")
}
