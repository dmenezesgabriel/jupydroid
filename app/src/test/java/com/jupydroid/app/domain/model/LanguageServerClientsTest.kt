package com.jupydroid.app.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The count that decides when a Space's language server has no user left: one process serves every
 * notebook on the Space, so the server may end only when the *last* one closes, and never because
 * another Space's notebook did.
 */
class LanguageServerClientsTest {
  private val clients = LanguageServerClients()

  @Test
  fun theOnlyClientClosing_isTheLastClose() {
    clients.opened(BASE_SPACE.id)

    assertTrue(clients.closed(BASE_SPACE.id))
  }

  @Test
  fun oneOfTwoClientsClosing_isNotTheLastClose() {
    clients.opened(BASE_SPACE.id)
    clients.opened(BASE_SPACE.id)

    assertFalse(clients.closed(BASE_SPACE.id))
    assertTrue(clients.closed(BASE_SPACE.id))
  }

  @Test
  fun anotherSpacesClient_keepsItsOwnCount() {
    clients.opened(BASE_SPACE.id)
    clients.opened("space-1")

    assertTrue("base's last client closed", clients.closed(BASE_SPACE.id))
    assertTrue("space-1's own last close is still its own", clients.closed("space-1"))
  }

  @Test
  fun aCloseWithoutAnOpen_isNotALastClose() {
    assertFalse(clients.closed(BASE_SPACE.id))
  }

  @Test
  fun aClientOpenedAfterTheLastClose_startsANewCount() {
    clients.opened(BASE_SPACE.id)
    assertTrue(clients.closed(BASE_SPACE.id))

    clients.opened(BASE_SPACE.id)

    assertTrue("the reopened notebook is the only client", clients.closed(BASE_SPACE.id))
  }
}
