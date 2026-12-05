package com.jupydroid.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import com.jupydroid.app.theme.JupydroidTheme

/**
 * Composes [content] under the app's own theme, the way every screen under test is drawn.
 *
 * The one-argument form keeps `JupydroidTheme`'s own default (`isSystemInDarkTheme()`), so a test
 * that says nothing about the theme still gets the theme the device hands it; the two-argument form
 * is for a test whose assertion is about a named palette.
 *
 * The fixture calls `setContent` rather than wrapping a composition, because it is the whole
 * environment rather than one more layer over it: `setContent { JupydroidTheme { … } }` restated at
 * every call site is a second home for the app's theme, and the extra level pushes each screen's own
 * content block past the two levels a reader is promised (ADR-0188).
 *
 * ```
 * setThemedContent { CellTypeControl(kind = CellKind.MARKDOWN, onPick = {}) }
 * ```
 */
internal fun ComposeContentTestRule.setThemedContent(content: @Composable () -> Unit) =
  setContent { JupydroidTheme(content = content) }

/** [setThemedContent] with the theme named, for a test whose assertion is about a palette. */
internal fun ComposeContentTestRule.setThemedContent(darkTheme: Boolean, content: @Composable () -> Unit) =
  setContent { JupydroidTheme(darkTheme = darkTheme, content = content) }

/**
 * [setThemedContent] in a window of [size], which is what a layout threshold is measured against:
 * `DeviceConfigurationOverride.ForcedSize` overrides the window the content is laid out in, and
 * every test that names a 320dp or 600dp boundary needs it.
 *
 * ```
 * setThemedContentAt(DpSize(320.dp, 640.dp)) { EditorTopBar(...) }
 * ```
 */
internal fun ComposeContentTestRule.setThemedContentAt(size: DpSize, content: @Composable () -> Unit) =
  setThemedContent { DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size), content) }

/**
 * [setThemedContent] in a [width]-wide window at a user font [scale]: the narrowest phone the app
 * is laid out for, at the size the system's "Font size" setting hands it.
 *
 * The window leads and the scale follows, which is the order every font-scale test arranged by
 * hand: a narrow box forces the row to its threshold, and the scale then decides what has to fit
 * inside that threshold.
 *
 * ```
 * setThemedContentAtPhoneWidth(fontScale) { SettingsScreen(...) }
 * ```
 */
internal fun ComposeContentTestRule.setThemedContentAtPhoneWidth(
  scale: Float,
  width: Dp = PHONE_WIDTH,
  content: @Composable () -> Unit,
) = setThemedContent { Box(Modifier.requiredWidth(width)) { AtFontScale(scale, content) } }
