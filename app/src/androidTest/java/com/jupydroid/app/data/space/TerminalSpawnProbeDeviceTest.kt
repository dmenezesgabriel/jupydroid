package com.jupydroid.app.data.space

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **A terminado-style `PtyProcess.spawn(['/bin/zsh'])` survives in the app domain** - the same
 * spawn `jupyter_server`'s terminals do, where the spawned child used to die ~1s in (pty EOF,
 * blank canvas).
 *
 * The kill was the app-domain seccomp filter trapping `setfsuid`/`setfsgid` (151/152 on arm64),
 * which zsh's startup calls through musl's setxid path: proot delivered the trapped SIGSYS, and
 * a delivery racing the tracee's own handler kills it. The patched proot answers those traps
 * -ENOSYS instead, which fake_id0's sysexit stage then overrides with its emulated result - no
 * signal, no race (tools/proot/patches/seccomp-sigsys-enosys.patch).
 *
 * The oracle is two-sided: the spawned zsh stays alive and answers a prompt write, and the
 * Space's `sigsys.log` records no `syscall=151`/`syscall=152` - answered traps never reach the
 * guest's handler, so a delivered one would still show up there. In the app process, where the
 * seccomp filter applies - see [SpaceProcessRun] for why `run-as` would answer a different
 * question. `Assume`-skipped where no rootfs ships; needs the tablet online for `apk add zsh`.
 *
 * ```
 * ANDROID_SERIAL=TABLET_SERIAL ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.jupydroid.app.data.space.TerminalSpawnProbeDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class TerminalSpawnProbeDeviceTest {
  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    check(privateImage) { "terminal-probe's image did not land" }
  }

  @Test(timeout = 300_000)
  fun aSpawnedZshSurvivesUnderTheAppFilter() {
    if (!File(privateRoot.dir, "bin/zsh").exists()) {
      val install = runInSpace(SPACE_SHELL, "-c", "apk add zsh", runtime = runtime)
      assertEquals("apk add zsh failed: ${install.output.take(OUTPUT_EXCERPT)}", 0, install.exitCode)
    }

    val script = File(privateRoot.dir, "tmp/pty_probe.py").apply {
      parentFile?.mkdirs()
      writeText(
        """
import os, select, time
from ptyprocess import PtyProcess

p = PtyProcess.spawn(["/bin/zsh"], cwd="/home/jupydroid", env=dict(os.environ, TERM="xterm-256color"))
out = b""
end = time.time() + 8
while time.time() < end and p.isalive():
    r, _, _ = select.select([p.fd], [], [], 1)
    if not r:
        continue
    try:
        chunk = os.read(p.fd, 4096)
    except OSError:
        break
    if not chunk:
        break
    out += chunk
print("PROBE alive=", p.isalive(), "out=", out[-200:], flush=True)
if p.isalive():
    p.terminate(force=True)
        """.trimIndent(),
      )
    }
    check(script.isFile) { "pty_probe.py did not land" }
    // A `setfsuid` line an earlier guest left behind: the shared log is append-only and no start
    // clears it, so any device a previous run touched already holds one. Written before the mark,
    // it is history - the assertion reads only what this run appended (ADR-0191), and a whole-file
    // read fails on it, which is what `SeccompRefusalLogTest` pins for the helper.
    File(privateRoot.dir, "tmp/sigsys.log").appendText("SIGSYS seccomp-refused syscall=151 arch=0xc00000b7\n")

    val mark = seccompLogMark(privateRoot.dir)
    val run = runInSpace(SPACE_SHELL, "-c", "python3 /tmp/pty_probe.py", runtime = runtime)
    assertTrue("spawned zsh did not stay alive: ${run.output}", "alive= True" in run.output)

    val refusals = seccompRefusalsSince(privateRoot.dir, mark)
    assertFalse(
      "a setfsuid/setfsgid trap was still delivered: $refusals",
      refusals.any { "syscall=151" in it || "syscall=152" in it },
    )
  }

  private companion object {
    const val OUTPUT_EXCERPT = 400

    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A Space this test owns: `apk add` mutates its rootfs, which no other suite should read. */
    val privateRoot by lazy { PrivateRootUnderTest(context, "terminal-probe") }

    /** The same environment a process in that Space gets in the app: proot plus its DNS source. */
    val runtime: SpaceRuntime by lazy {
      SpaceDirs(privateRoot.dir).ensure()
      SpaceRuntime(privateRoot.dir, File(privateRoot.nativeDir), androidDnsServerSource(context))
    }

    /** The image, extracted once for the class - 407 MB, so not per method. */
    val privateImage: Boolean by lazy {
      privateRoot.extract()
      true
    }

    @JvmStatic
    @AfterClass
    fun removeThePrivateRoot() {
      privateRoot.delete()
    }
  }
}
