package com.jupydroid.app.ui.editor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jupydroid.app.theme.Spacing

/**
 * The spinner beside a running cell: a static 270-degree arc rotated at frame rate, drawn once
 * and turned by a graphics layer instead of Material3's [androidx.compose.material3.CircularProgressIndicator],
 * which redraws a changing arc every vsync and cost the running-cell progress path ~1.75 cores on
 * the tablet.
 */
@Composable
internal fun RunningSpinner() {
  val transition = rememberInfiniteTransition(label = "running-spinner")
  val angle by transition.animateFloat(
    initialValue = 0f,
    targetValue = SPINNER_FULL_TURN_DEGREES,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = SPINNER_TURN_MILLIS, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "running-spinner-angle",
  )
  val color = MaterialTheme.colorScheme.primary
  val density = LocalDensity.current
  val stroke = remember(density) { Stroke(width = with(density) { SPINNER_STROKE.toPx() }, cap = StrokeCap.Round) }
  Canvas(
    modifier = Modifier
      .padding(start = Spacing.sm)
      .size(SPINNER_SIZE)
      .graphicsLayer { rotationZ = angle }
      .semantics { contentDescription = "Running" },
  ) {
    drawArc(color = color, startAngle = 0f, sweepAngle = SPINNER_SWEEP_DEGREES, useCenter = false, style = stroke)
  }
}

/** Deliberately smaller than the 24dp icons around it: it is a status, not a control. */
private val SPINNER_SIZE = 16.dp

/** `CircularProgressIndicator`'s own default is 4dp, which at [SPINNER_SIZE] is a disc. */
private val SPINNER_STROKE = 2.dp

/** One turn a second and a half: the cadence the running cell has always turned at. */
private const val SPINNER_TURN_MILLIS = 1500
private const val SPINNER_FULL_TURN_DEGREES = 360f
private const val SPINNER_SWEEP_DEGREES = 270f
