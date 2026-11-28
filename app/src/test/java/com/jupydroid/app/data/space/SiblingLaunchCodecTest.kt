package com.jupydroid.app.data.space

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class SiblingLaunchCodecTest {

  private fun request(
    argv: List<String> = listOf("--rootfs=.", "/bin/echo", "hi"),
    cwd: String = "/home/jupydroid/.proot-distro/installed-rootfs/alpine",
    env: Map<String, String> = mapOf("HOME" to "/root", "PATH" to "/bin"),
    pty: Boolean = false,
  ) = SiblingSpawnRequest(argv = argv, cwd = cwd, env = env, pty = pty)

  @Test
  fun aRequestRoundTrips() {
    val wire = ByteArrayOutputStream()
    SiblingLaunchCodec.writeRequest(wire, request())

    assertEquals(request(), SiblingLaunchCodec.readRequest(ByteArrayInputStream(wire.toByteArray())))
  }

  @Test
  fun aPtyRequestKeepsItsFlag() {
    val wire = ByteArrayOutputStream()
    SiblingLaunchCodec.writeRequest(wire, request(pty = true))

    assertTrue(SiblingLaunchCodec.readRequest(ByteArrayInputStream(wire.toByteArray())).pty)
  }

  @Test
  fun aNonJsonHeaderIsRefusedWithWhatArrived() {
    val wire = ByteArrayOutputStream().also { writeRaw(it, "not json") }

    val refusal = refusalOf(wire)

    assertTrue("$refusal", refusal is MalformedSpawnRequest && refusal.message!!.contains("not json"))
  }

  @Test
  fun aHeaderMissingArgvIsRefused() {
    val wire = ByteArrayOutputStream().also { writeRaw(it, """{"cwd":"/","env":{},"pty":false}""") }

    val refusal = refusalOf(wire)

    assertTrue("$refusal", refusal is MalformedSpawnRequest && refusal.message!!.contains("argv"))
  }

  @Test
  fun aTruncatedHeaderIsRefusedRatherThanReadForever() {
    val wire = ByteArrayOutputStream().also { writeRaw(it, """{"argv":[""") }
    val refusal = refusalOf(wire.toByteArray().take(8).toByteArray())

    assertTrue("$refusal", refusal is MalformedSpawnRequest)
  }

  @Test
  fun everyFrameKindRoundTrips() {
    val frames = listOf<SiblingFrame>(
      SiblingFrame.Stdin(byteArrayOf(104, 105)),
      SiblingFrame.StdinEof,
      SiblingFrame.Signal(2),
      SiblingFrame.Stdout(byteArrayOf(111, 117, 116)),
      SiblingFrame.Stderr(byteArrayOf(101, 114, 114)),
      SiblingFrame.Exited(42),
    )
    val wire = ByteArrayOutputStream()
    frames.forEach { SiblingLaunchCodec.writeFrame(wire, it) }

    val read = ByteArrayInputStream(wire.toByteArray())
    val back = generateSequence { SiblingLaunchCodec.readFrame(read) }.toList()

    assertEquals(frames.size, back.size)
    frames.zip(back).forEach { (sent, got) -> assertFrameEquals(sent, got) }
  }

  @Test
  fun aCleanEndOfStreamReadsAsNullNotAnError() {
    assertNull(SiblingLaunchCodec.readFrame(ByteArrayInputStream(byteArrayOf())))
  }

  private fun refusalOf(wire: ByteArrayOutputStream) = refusalOf(wire.toByteArray())

  private fun refusalOf(bytes: ByteArray) =
    runCatching { SiblingLaunchCodec.readRequest(ByteArrayInputStream(bytes)) }.exceptionOrNull()

  private fun assertFrameEquals(sent: SiblingFrame, got: SiblingFrame): Unit = when (sent) {
    is SiblingFrame.Stdin -> assertArrayEquals(sent.bytes, (got as SiblingFrame.Stdin).bytes)
    is SiblingFrame.Stdout -> assertArrayEquals(sent.bytes, (got as SiblingFrame.Stdout).bytes)
    is SiblingFrame.Stderr -> assertArrayEquals(sent.bytes, (got as SiblingFrame.Stderr).bytes)
    else -> assertEquals(sent, got)
  }

  private fun writeRaw(out: ByteArrayOutputStream, header: String) {
    val bytes = header.toByteArray(Charsets.UTF_8)
    out.write(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
    out.write(bytes)
  }
}
