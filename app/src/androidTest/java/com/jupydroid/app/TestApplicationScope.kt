package com.jupydroid.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The application scope a terminal screen's shell-end runs on, for instrumented tests that compose
 * the screen without the app container.
 *
 * One process-wide scope is the honest stand-in: it outlives every composition and every
 * `ViewModelStore` the same way `AppContainer.applicationScope` outlives a screen, and none of
 * these tests closes a tab, so nothing is asked of it.
 *
 * ```
 * TerminalPaneScreen(session, gateway, applicationScope = testApplicationScope)
 * ```
 */
internal val testApplicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
