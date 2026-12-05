package com.jupydroid.app.ui

import android.content.res.Configuration.UI_MODE_NIGHT_MASK
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.theme.DarkEditorPalette
import com.jupydroid.app.theme.EditorPalette
import com.jupydroid.app.theme.LightEditorPalette
import com.jupydroid.app.theme.LocalEditorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The suite's composition fixtures hand their content the environment each one names.
 *
 * Instrumented rather than JVM because what is asserted is what a composition provider actually
 * resolves and what window a forced size actually lays content out in; neither exists outside a
 * Compose host.
 */
@RunWith(AndroidJUnit4::class)
class ThemedContentTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun theDarkFormHandsTheContentTheAppsDarkPalette() {
    var seen: EditorPalette? = null
    compose.setThemedContent(darkTheme = true) {
      seen = LocalEditorPalette.current
      Box(Modifier.testTag(CONTENT))
    }

    compose.waitForIdle()

    assertSame(DarkEditorPalette, seen)
  }

  @Test
  fun theLightFormHandsTheContentTheAppsLightPalette() {
    var seen: EditorPalette? = null
    compose.setThemedContent(darkTheme = false) {
      seen = LocalEditorPalette.current
      Box(Modifier.testTag(CONTENT))
    }

    compose.waitForIdle()

    assertSame(LightEditorPalette, seen)
  }

  /** The one-argument form says nothing, so the content gets the theme the device hands the app. */
  @Test
  fun thePlainFormFollowsTheNightModeTheDeviceReports() {
    var seen: EditorPalette? = null
    var dark = false
    compose.setThemedContent {
      seen = LocalEditorPalette.current
      val configuration = LocalConfiguration.current
      dark = configuration.uiMode and UI_MODE_NIGHT_MASK == UI_MODE_NIGHT_YES
      Box(Modifier.testTag(CONTENT))
    }

    compose.waitForIdle()

    val expected = DarkEditorPalette.takeIf { dark } ?: LightEditorPalette
    assertSame(expected, seen)
  }

  @Test
  fun theForcedSizeIsTheWindowTheContentIsLaidOutIn() {
    compose.setThemedContentAt(SIZE) {
      Box(Modifier.fillMaxWidth().testTag(CONTENT))
    }

    val askedWidth = SIZE.width
    val laidOut = laidOutWidth()
    assertEquals(askedWidth.value, laidOut.value, LAYOUT_TOLERANCE_DP)
  }

  /** The phone-width form is a window and a font scale at once: the narrowest phone, at a grown font. */
  @Test
  fun thePhoneWidthAtTheGrownFontIsTheWindowAndTheDensityTheContentSees() {
    var seenFontScale = 0f
    compose.setThemedContentAtPhoneWidth(PHONE_FONT_SCALE) {
      val density = LocalDensity.current
      seenFontScale = density.fontScale
      Box(Modifier.fillMaxWidth().testTag(CONTENT))
    }

    compose.waitForIdle()

    assertEquals(PHONE_WIDTH.value, laidOutWidth().value, LAYOUT_TOLERANCE_DP)
    assertEquals(PHONE_FONT_SCALE, seenFontScale)
  }

  /** The width the layout gave the fixture's content, one link per expression. */
  private fun laidOutWidth(): Dp {
    val node = compose.onNodeWithTag(CONTENT)
    val bounds = node.getUnclippedBoundsInRoot()
    return bounds.width
  }

  private companion object {
    const val CONTENT = "themed-content"

    /** A dp is 1-3 px depending on the device's density, so a laid-out width lands within one. */
    const val LAYOUT_TOLERANCE_DP = 1f
    val SIZE = DpSize(320.dp, 640.dp)

    /** The system's largest standard font size, which is what a fixed-height control is measured against. */
    const val PHONE_FONT_SCALE = 2f
  }
}
