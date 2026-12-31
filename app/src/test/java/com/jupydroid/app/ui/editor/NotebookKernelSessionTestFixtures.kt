package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelPreference
import com.jupydroid.app.domain.port.KernelSession

internal fun testSession(
  gateway: KernelGateway,
  space: Space,
  callbacks: NotebookKernelSessionCallbacks = NotebookKernelSessionCallbacks(),
  setup: NotebookKernelSessionSetup = NotebookKernelSessionSetup(),
  documentPath: () -> String,
): NotebookKernelSession = NotebookKernelSession(gateway, space, callbacks, setup, documentPath)

internal fun testSessionSetup(
  attachedTo: KernelSession? = null,
  kernelPreference: KernelPreference? = null,
): NotebookKernelSessionSetup = NotebookKernelSessionSetup(attachedTo = attachedTo, kernelPreference = kernelPreference)

internal fun testSessionCallbacks(
  onConnectedChanged: (Boolean) -> Unit = {},
  onBound: (KernelSession) -> Unit = {},
): NotebookKernelSessionCallbacks = NotebookKernelSessionCallbacks(onConnectedChanged, onBound)
