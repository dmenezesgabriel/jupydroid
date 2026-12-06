package com.jupydroid.app.domain.model

/**
 * How many clients one Space's language server has open - the count that decides when the shared
 * `pylsp` has no user left.
 *
 * One process serves every notebook on a Space, so the server may end only when the last client
 * closes: a covered tab, a second notebook and a run outliving its screen all keep it. Pure state:
 * it names no process and imports no port, so the screen that owns the server decides what the last
 * close does.
 *
 * ```
 * clients.opened(space.id)
 * if (clients.closed(space.id)) languageServer.stop(space)
 * ```
 */
class LanguageServerClients {
  private val lock = Any()
  private val openBySpace = mutableMapOf<String, Int>()

  /** [spaceId] gained a client - the server may start lazily on its first ask. */
  fun opened(spaceId: String) = synchronized(lock) {
    openBySpace[spaceId] = (openBySpace[spaceId] ?: 0) + 1
  }

  /** True only when this close took [spaceId] from one client to none. */
  fun closed(spaceId: String): Boolean = synchronized(lock) {
    val open = openBySpace[spaceId] ?: return@synchronized false
    if (open > 1) {
      openBySpace[spaceId] = open - 1
      return@synchronized false
    }
    openBySpace.remove(spaceId)
    true
  }
}
