package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The keyring socket's same-uid decision, driven with a fake credential source: only the app's
 * own uid is admitted, another uid is refused with its uid recorded, and an unknown uid is
 * refused. The refusal log fields carry the Space and uid and never a token or password.
 */
class SpaceKeyringPeerGateTest {
  private data class FakePeer(val label: String)

  private val credentials = mapOf(FakePeer("same") to SAME_UID, FakePeer("other") to OTHER_UID)
  private val gate = SameUidPeerGate<FakePeer>(ownUid = SAME_UID, peerUidOf = ::peerUidFor)

  private fun peerUidFor(peer: FakePeer): Int? {
    if (peer.label == "broken") error("credentials unavailable")
    return credentials[peer]
  }

  @Test
  fun theAppsOwnUidIsAdmitted() {
    val verdict = gate.check(FakePeer("same"))

    assertEquals(PeerAdmission(admitted = true, peerUid = SAME_UID), verdict)
  }

  @Test
  fun anotherUidIsRefusedAndItsUidRecorded() {
    val verdict = gate.check(FakePeer("other"))

    assertEquals(PeerAdmission(admitted = false, peerUid = OTHER_UID), verdict)
    assertFalse(verdict.admitted)
  }

  @Test
  fun anUnknownPeerUidIsRefused() {
    val verdict = gate.check(FakePeer("absent"))

    assertFalse(verdict.admitted)
    assertEquals(null, verdict.peerUid)
  }

  @Test
  fun aPeerWhoseCredentialsFailIsRefusedAsUnknown() {
    val verdict = gate.check(FakePeer("broken"))

    assertEquals(PeerAdmission(admitted = false, peerUid = null), verdict)
  }

  @Test
  fun refusalFieldsCarryOnlyTheSpaceAndUidAsStructuredJson() {
    val fields = keyringPeerRefusalFields("space-1", OTHER_UID)

    assertEquals(mapOf("space" to "space-1", "peerUid" to "101"), fields)
    assertEquals(mapOf("space" to "space-1", "peerUid" to "unknown"), keyringPeerRefusalFields("space-1", null))
    val json = spaceLogLine("keyring.peer.refused", fields)
    assertEquals("""{"stage":"keyring.peer.refused","space":"space-1","peerUid":"101"}""", json)
  }

  private companion object {
    const val SAME_UID = 100
    const val OTHER_UID = 101
  }
}
