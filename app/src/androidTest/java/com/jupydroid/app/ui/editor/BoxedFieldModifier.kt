package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The modifier a field is drawn with: boxed at full width when [boxed], untouched otherwise.
 *
 * The boxed arm is built only when it is drawn: `cellEditorBox` draws a border around the field,
 * and building it for the plain case would change the bounds the case under test measures.
 */
@Composable
internal fun boxedFieldModifier(boxed: Boolean): Modifier {
  if (!boxed) return Modifier
  val full = Modifier.fillMaxWidth()
  return full.cellEditorBox(editing = true)
}
