package com.jupydroid.app.data.space

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * Answers every request `200`, the way a server whose event loop is free does.
 *
 * A JVM test's fake `jupyter_server` ([FakeJupyterServerScript]) reports a port; the launcher now
 * waits for that port to *answer* before it calls the start complete. `QueueDispatcher` would block
 * a request with no response enqueued, which is exactly the not-yet-serving state these tests do not
 * mean to reproduce, so every fake that reports a port answers through this.
 */
internal class AnsweringMockServer : Dispatcher() {
  override fun dispatch(request: RecordedRequest): MockResponse = MockResponse(code = 200)
}
