package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.SiblingProotEvent
import com.jupydroid.app.domain.port.SiblingProotLaunch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The real spawn, proven through [FakeProotScript]: the launcher execs `libproot.so` with the
 * rootfs and the translated args, and the guest's output and status come back as events.
 */
class ProotSiblingLauncherTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val nativeLibraryDir: File get() = tempFolder.newFolder("lib").apply { FakeProotScript.installIn(this) }

  private fun rootfs(name: String = "rootfs") = tempFolder.newFolder(name).apply { File(this, "tmp").mkdirs() }

  @Test
  fun aGuestRunsUnderItsOwnProotAndItsOutputAndExitComeBack() = runBlocking {
    val root = rootfs()
    FakeProotScript.program(root, "/bin/echo-script", "echo guest-out; echo guest-err >&2")

    val process = ProotSiblingLauncher(nativeLibraryDir).launch(
      SiblingProotLaunch(
        rootfsPath = root.path,
        prootArgs = listOf("-w", "/", "-b", "/dev"),
        command = listOf("/bin/echo-script"),
        env = emptyMap(),
      ),
    )

    val events = process.events().toList()
    assertEquals(SiblingProotEvent.Exited(0), events.last())
    val out = events.filterIsInstance<SiblingProotEvent.Stdout>().joinToString("") { String(it.bytes) }
    val err = events.filterIsInstance<SiblingProotEvent.Stderr>().joinToString("") { String(it.bytes) }
    assertTrue("stdout: $out", "guest-out" in out)
    assertTrue("stderr: $err", "guest-err" in err)
  }

  @Test
  fun theExitStatusIsTheGuestsOwn() = runBlocking {
    val root = rootfs("rootfs-fail")
    FakeProotScript.program(root, "/bin/fail", "exit 7")

    val events = ProotSiblingLauncher(nativeLibraryDir).launch(
      SiblingProotLaunch(root.path, emptyList(), listOf("/bin/fail"), emptyMap()),
    ).events().toList()

    assertEquals(SiblingProotEvent.Exited(7), events.last())
  }

  @Test
  fun theGuestInheritsOnlyTheRequestEnvironmentPlusProotsOwn() = runBlocking {
    val root = rootfs("rootfs-env")
    FakeProotScript.program(root, "/bin/showenv", "env | grep -E '^(GUEST_VAR|HOME)=' || true")

    val events = ProotSiblingLauncher(nativeLibraryDir).launch(
      SiblingProotLaunch(
        root.path,
        emptyList(),
        listOf("/bin/showenv"),
        mapOf("GUEST_VAR" to "yes", "PATH" to "/usr/bin:/bin"),
      ),
    ).events().toList()

    val out = events.filterIsInstance<SiblingProotEvent.Stdout>().joinToString("") { String(it.bytes) }
    assertTrue("env: $out", "GUEST_VAR=yes" in out)
    assertTrue("the app's environment must not leak: $out", "HOME=" !in out)
  }

  @Test
  fun destroyEndsAGuestStillRunning() = runBlocking {
    val root = rootfs("rootfs-sleep")
    FakeProotScript.program(root, "/bin/sleeper", "sleep 30")

    val process = ProotSiblingLauncher(nativeLibraryDir).launch(
      SiblingProotLaunch(root.path, emptyList(), listOf("/bin/sleeper"), emptyMap()),
    )
    process.destroy()

    val events = process.events().toList()
    assertTrue("destroy must end the run: $events", events.last() is SiblingProotEvent.Exited)
  }
}
