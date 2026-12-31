package com.jupydroid.app.data.space

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * One `u32be` length-prefixed UTF-8 frame, bounded before allocation, for the Space keyring
 * socket (ADR-0244).
 */
internal object SpaceKeyringFrames {
  fun write(output: OutputStream, payload: ByteArray) {
    val maximum = SpaceKeyringCodec.MAX_FRAME_BYTES
    if (payload.size > maximum) {
      throw MalformedKeyringRequest("frame length ${payload.size} exceeds $maximum bytes")
    }
    val header = ByteBuffer.allocate(Int.SIZE_BYTES)
    header.putInt(payload.size)
    output.write(header.array())
    output.write(payload)
    output.flush()
  }

  fun read(input: InputStream): String? {
    val first = input.read()
    if (first == -1) return null
    val data = DataInputStream(input)
    val header = ByteArray(Int.SIZE_BYTES)
    header[0] = first.toByte()
    readInto(data, header, Int.SIZE_BYTES - 1, "frame header")
    val size = ByteBuffer.wrap(header).int
    val maximum = SpaceKeyringCodec.MAX_FRAME_BYTES
    if (size < 0 || size > maximum) {
      throw MalformedKeyringRequest("frame length $size is outside 0..$maximum bytes")
    }
    val payload = ByteArray(size)
    readInto(data, payload, size, "$size-byte payload")
    return String(payload, Charsets.UTF_8)
  }

  private fun readInto(data: DataInputStream, target: ByteArray, count: Int, what: String) {
    try {
      data.readFully(target, target.size - count, count)
    } catch (failure: EOFException) {
      throw MalformedKeyringRequest("keyring frame ended inside its $what (${failure.message})", failure)
    }
  }
}
