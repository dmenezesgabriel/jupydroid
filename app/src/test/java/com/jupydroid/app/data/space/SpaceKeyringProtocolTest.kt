package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * The tiny length-prefixed JSON wire between a Space's Python keyring plugin and the app's
 * keyring service: every request and response survives a byte round trip, a clean close reads as
 * null, and an oversized or malformed frame is refused before it is allocated.
 */
class SpaceKeyringProtocolTest {
  @Test
  fun setRequestRoundTripsIncludingUnicodeAndNewlines() {
    val request = SpaceKeyringRequest.Set("google-colab-cli", "oauth_token", "token {\"a\":\"b\"}\n✓")
    val bytes = encode { SpaceKeyringCodec.writeRequest(it, request) }

    assertEquals(request, SpaceKeyringCodec.readRequest(ByteArrayInputStream(bytes.toByteArray())))
  }

  @Test
  fun getAndDeleteRequestsRoundTrip() {
    val requests = listOf(
      SpaceKeyringRequest.Get("service", "user"),
      SpaceKeyringRequest.Delete("service", "user"),
    )
    requests.forEach { request ->
      val bytes = encode { SpaceKeyringCodec.writeRequest(it, request) }
      assertEquals(request, SpaceKeyringCodec.readRequest(ByteArrayInputStream(bytes.toByteArray())))
    }
  }

  @Test
  fun responsesRoundTripTheirKindAndPayload() {
    val responses = listOf(
      SpaceKeyringResponse.Found("secret"),
      SpaceKeyringResponse.Missing,
      SpaceKeyringResponse.Stored,
      SpaceKeyringResponse.Deleted(removed = true),
      SpaceKeyringResponse.Deleted(removed = false),
      SpaceKeyringResponse.Failed("no socket"),
    )
    responses.forEach { response ->
      val bytes = encode { SpaceKeyringCodec.writeResponse(it, response) }
      assertEquals(response, SpaceKeyringCodec.readResponse(ByteArrayInputStream(bytes.toByteArray())))
    }
  }

  @Test
  fun aCleanCloseReadsAsNoRequestOrResponse() {
    assertNull(SpaceKeyringCodec.readRequest(ByteArrayInputStream(ByteArray(0))))
    assertNull(SpaceKeyringCodec.readResponse(ByteArrayInputStream(ByteArray(0))))
  }

  @Test
  fun anOversizedFrameIsRefusedBeforeAllocation() {
    val header = byteArrayOf(0x7f, 0xff.toByte(), 0xff.toByte(), 0xff.toByte())
    val failure = assertThrows(MalformedKeyringRequest::class.java) {
      SpaceKeyringCodec.readRequest(ByteArrayInputStream(header))
    }
    val raw = failure.message
    val message = raw.orEmpty()
    assertTrue(message, "1048576" in message)
  }

  @Test
  fun aTruncatedFrameIsRefusedNamingTheBytesThatWereMissing() {
    val header = byteArrayOf(0x00, 0x00, 0x00, 0x10, 0x7b)
    val failure = assertThrows(MalformedKeyringRequest::class.java) {
      SpaceKeyringCodec.readRequest(ByteArrayInputStream(header))
    }
    val raw = failure.message
    val message = raw.orEmpty()
    assertTrue(message, "16" in message)
  }

  @Test
  fun aRequestWithAnUnknownOperationIsRefused() {
    val text = """{"operation":"rename","service":"s","username":"u"}"""
    val bytes = lengthPrefixed(text)

    val failure = assertThrows(MalformedKeyringRequest::class.java) {
      SpaceKeyringCodec.readRequest(ByteArrayInputStream(bytes))
    }
    val raw = failure.message
    val message = raw.orEmpty()
    assertTrue(message, "rename" in message)
  }

  @Test
  fun aSetWithoutAPasswordIsRefused() {
    val text = """{"operation":"set","service":"s","username":"u"}"""
    val bytes = lengthPrefixed(text)

    assertThrows(MalformedKeyringRequest::class.java) {
      SpaceKeyringCodec.readRequest(ByteArrayInputStream(bytes))
    }
  }

  private fun lengthPrefixed(text: String): ByteArray {
    val payload = text.toByteArray(Charsets.UTF_8)
    val output = ByteArrayOutputStream()
    output.write(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(payload.size).array())
    output.write(payload)
    return output.toByteArray()
  }

  private fun encode(write: (OutputStream) -> Unit): ByteArrayOutputStream {
    val output = ByteArrayOutputStream()
    write(output)
    return output
  }
}
