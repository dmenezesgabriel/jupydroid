package com.jupydroid.app.data.space

/**
 * Decodes one keyring operation into the store and wraps its answer: every failure travels back
 * to the plugin as [SpaceKeyringResponse.Failed] prose instead of breaking the socket mid-reply.
 *
 * ```
 * SpaceKeyringHandler(SpaceKeyringStore(root, AndroidKeystoreCipher())).handle(request)
 * ```
 */
class SpaceKeyringHandler(private val store: KeyringSecretStore) {
  @Suppress("TooGenericExceptionCaught") // a keystore failure's type is the platform's to choose
  fun handle(request: SpaceKeyringRequest): SpaceKeyringResponse = try {
    dispatch(request)
  } catch (failure: Exception) {
    SpaceKeyringResponse.Failed(failure.message ?: failure.toString())
  }

  private fun dispatch(request: SpaceKeyringRequest): SpaceKeyringResponse = when (request) {
    is SpaceKeyringRequest.Get -> getResponse(request)
    is SpaceKeyringRequest.Set -> setResponse(request)
    is SpaceKeyringRequest.Delete -> deleteResponse(request)
  }

  private fun getResponse(request: SpaceKeyringRequest.Get): SpaceKeyringResponse {
    val password = store.get(request.service, request.username) ?: return SpaceKeyringResponse.Missing
    return SpaceKeyringResponse.Found(password)
  }

  private fun setResponse(request: SpaceKeyringRequest.Set): SpaceKeyringResponse {
    store.set(request.service, request.username, request.password)
    return SpaceKeyringResponse.Stored
  }

  private fun deleteResponse(request: SpaceKeyringRequest.Delete): SpaceKeyringResponse {
    val removed = store.delete(request.service, request.username)
    return SpaceKeyringResponse.Deleted(removed)
  }
}
