package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.model.KernelInputRequest
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelChoice
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelGatewayContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The fake is what the UI runs against where no Space can run, so it owes the same contract. */
class FakeKernelGatewayContractTest : KernelGatewayContract() {
  override fun gateway(): KernelGateway = FakeKernelGateway()

  /** No kernel waits on the answer here, so recording it is the whole of what the fake can do. */
  @Test
  fun replyInput_recordsTheAnswerAgainstItsRequest() = runTest {
    val fake = FakeKernelGateway()
    val request = KernelInputRequest(prompt = "Name?", password = false, requestHeader = "{}")

    fake.replyInput(fake.connect(Space(id = "base", name = "Base", kernels = emptyList()), "a.ipynb"), request, "Ada")

    assertEquals(listOf(request to "Ada"), fake.inputReplies)
  }

  /** A `Spec` is a request to start one, so the id is the fake's; only `Running` brings one it must keep. */
  @Test
  fun connect_mintsItsOwnKernelIdUnlessTheChoiceNamesALiveOne() = runTest {
    val fake = FakeKernelGateway()
    val base = Space(id = "base", name = "Base", kernels = emptyList())

    val started = fake.connect(base, "a.ipynb", KernelChoice.Spec("python3"))
    val chosen = fake.connect(base, "a.ipynb", null)
    val joined = fake.connect(base, "a.ipynb", KernelChoice.Running("live-1"))

    assertEquals("fake-kernel-1", started.kernelId)
    assertEquals("fake-kernel-2", chosen.kernelId)
    assertEquals("live-1", joined.kernelId)
  }
}
