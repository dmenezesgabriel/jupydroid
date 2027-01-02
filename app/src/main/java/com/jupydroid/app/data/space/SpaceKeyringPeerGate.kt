package com.jupydroid.app.data.space

/**
 * The verdict of the keyring socket's peer check: only a connection whose uid is this app's own
 * may be served (ADR-0247).
 */
internal data class PeerAdmission(val admitted: Boolean, val peerUid: Int?)

/**
 * The same-uid decision for a keyring connection, generic over the peer handle so a JVM test can
 * drive it with a fake credential source while production passes a LocalSocket through the real
 * peer-credentials call.
 *
 * ```
 * SameUidPeerGate<LocalSocket>(Process.myUid()) { it.peerCredentials.uid }.check(socket)
 * ```
 */
internal class SameUidPeerGate<Peer>(private val ownUid: Int, private val peerUidOf: (Peer) -> Int?) {
  fun check(peer: Peer): PeerAdmission {
    val peerUid = runCatching { peerUidOf(peer) }.getOrNull()
    return PeerAdmission(admitted = peerUid == ownUid, peerUid = peerUid)
  }
}

/** Structured log fields for a refused keyring peer: the Space and uid, never a secret. */
internal fun keyringPeerRefusalFields(spaceId: String, peerUid: Int?): Map<String, String> =
  mapOf("space" to spaceId, "peerUid" to (peerUid?.toString() ?: "unknown"))
