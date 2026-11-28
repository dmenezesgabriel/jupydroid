package com.jupydroid.app.data.space

import com.jupydroid.app.data.fake.FakeSiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotEvent
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class SiblingSpawnSessionTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val spaceDir: File get() = tempFolder.root
  private val launcher = FakeSiblingProotLauncher()

  private fun rootfs() = File(spaceDir, "r").apply { mkdirs() }

  private fun request(argv: List<String>) = SiblingSpawnRequest(argv = argv, cwd = "/", env = emptyMap(), pty = false)

  private fun wire(frames: List<SiblingFrame> = emptyList()): Pair<ByteArrayInputStream, ByteArrayOutputStream> {
    val input = ByteArrayOutputStream()
    frames.forEach { SiblingLaunchCodec.writeFrame(input, it) }
    return ByteArrayInputStream(input.toByteArray()) to ByteArrayOutputStream()
  }

  private fun frames(out: ByteArrayOutputStream): List<SiblingFrame> {
    val read = ByteArrayInputStream(out.toByteArray())
    return generateSequence { SiblingLaunchCodec.readFrame(read) }.toList()
  }

  @Test
  fun aGuestsOutputAndExitAreRelayedAsFrames() = runBlocking {
    rootfs()
    launcher.events = flow {
      emit(SiblingProotEvent.Stdout("hello".toByteArray()))
      emit(SiblingProotEvent.Stderr("oops".toByteArray()))
      emit(SiblingProotEvent.Exited(3))
    }
    val (input, output) = wire()

    SiblingSpawnSession(spaceDir, launcher).serve(request(listOf("--rootfs=.", "/bin/x")), null, input, output)

    val got = frames(output)
    assertEquals(3, got.size)
    assertArrayEquals("hello".toByteArray(), (got[0] as SiblingFrame.Stdout).bytes)
    assertArrayEquals("oops".toByteArray(), (got[1] as SiblingFrame.Stderr).bytes)
    assertEquals(SiblingFrame.Exited(3), got[2])
  }

  @Test
  fun stdinAndSignalFramesReachTheGuest() = runBlocking {
    rootfs()
    // Still running while the frames arrive - a completed events() flow would close the read first.
    launcher.events = flow { kotlinx.coroutines.awaitCancellation() }
    val (input, output) = wire(
      listOf(
        SiblingFrame.Stdin("type".toByteArray()),
        SiblingFrame.StdinEof,
        SiblingFrame.Signal(2),
      ),
    )

    SiblingSpawnSession(spaceDir, launcher).serve(request(listOf("--rootfs=.", "/bin/x")), null, input, output)

    assertArrayEquals("type".toByteArray(), launcher.process!!.written.single())
    assertTrue(launcher.process!!.stdinClosed)
    assertEquals(listOf(2), launcher.process!!.signals)
  }

  @Test
  fun theGuestsEndClosesTheClientInput() = runBlocking {
    rootfs()
    launcher.events = flow { emit(SiblingProotEvent.Exited(0)) }
    var closed = false
    val (input, output) = wire()

    SiblingSpawnSession(spaceDir, launcher).serve(
      request(listOf("--rootfs=.", "/bin/x")),
      null,
      input,
      output,
      { closed = true },
    )

    // close() alone cannot interrupt a socket read parked in another thread; the session
    // must run the caller's shutdown hook so the inbound pump can leave.
    assertTrue(closed)
  }

  @Test
  fun aClientWalkingAwayDestroysTheGuest() = runBlocking {
    rootfs()
    launcher.events = flow { kotlinx.coroutines.delay(10_000) }
    val (input, output) = wire() // empty stream = client closed at once

    SiblingSpawnSession(spaceDir, launcher).serve(request(listOf("--rootfs=.", "/bin/x")), null, input, output)

    assertTrue(launcher.process!!.destroyed)
  }

  @Test
  fun aRefusedRequestAnswersAsGuestStderrAndExit() = runBlocking {
    val (input, output) = wire()

    SiblingSpawnSession(spaceDir, launcher).serve(request(listOf("--rootfs=/not-there", "/bin/x")), null, input, output)

    val got = frames(output)
    assertEquals(2, got.size)
    val stderr = String((got[0] as SiblingFrame.Stderr).bytes)
    assertTrue("$stderr", stderr.contains("/not-there"))
    assertEquals(SiblingFrame.Exited(125), got[1])
  }

  @Test
  fun theTranslatedSpecIsWhatTheLauncherSees() = runBlocking {
    val r = rootfs()

    SiblingSpawnSession(spaceDir, launcher).serve(
      request(listOf("--rootfs=/r", "/bin/x", "-y")),
      null,
      wire().first,
      ByteArrayOutputStream(),
    )

    assertEquals(r.path, launcher.launch!!.rootfsPath)
    assertEquals(listOf("/bin/x", "-y"), launcher.launch!!.command)
  }
}
