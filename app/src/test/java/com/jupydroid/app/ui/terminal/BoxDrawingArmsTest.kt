package com.jupydroid.app.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The box-drawing class (U+2500–257F) the terminal draws itself: its arms, its four rounded corners,
 * and the code points it leaves to the font.
 *
 * The expected arms are derived from the JDK's own Unicode names (`Character.getName`), not from the
 * table under test: an entry is the glyph's definition, so a second copy of the same literals would
 * agree with any typo. A dash pattern reads as its solid arm, which is the drawing rule the PRD
 * records as out of scope (ADR-0228).
 *
 * The pixels these shapes produce are `CellPixelsTest`'s and `TerminalBoxSeamsTest`'s.
 */
class BoxDrawingArmsTest {
  @Test
  fun everyArmIsTheOneItsUnicodeNameStates() {
    for (codePoint in FIRST_BOX..LAST_BOX) {
      val name = requireNotNull(Character.getName(codePoint)) { "U+${codePoint.toString(16)} has no name" }
      if (name.contains("ARC") || name.contains("DIAGONAL")) continue
      assertEquals("U+${codePoint.toString(16)} $name", armsNamed(name), CellGlyphs.armsOf(codePoint))
    }
  }

  /** The four rounded corners are arcs, not arms: a quarter circle at the cell's own corner. */
  @Test
  fun theFourRoundedCornersAreArcs() {
    assertEquals(BoxArc.DownRight, CellGlyphs.arcOf(FIRST_ARC))
    assertEquals(BoxArc.DownLeft, CellGlyphs.arcOf(FIRST_ARC + 1))
    assertEquals(BoxArc.UpLeft, CellGlyphs.arcOf(FIRST_ARC + 2))
    assertEquals(BoxArc.UpRight, CellGlyphs.arcOf(FIRST_ARC + 3))
    for (codePoint in FIRST_ARC..FIRST_ARC + 3) {
      assertNull("U+${codePoint.toString(16)} is an arc, not an arm", CellGlyphs.armsOf(codePoint))
    }
  }

  /** A diagonal joins no neighbour's ink, so it stays the font's, as braille and emoji do. */
  @Test
  fun theDiagonalsStayWithTheFont() {
    for (codePoint in FIRST_DIAGONAL..LAST_DIAGONAL) {
      assertFalse("U+${codePoint.toString(16)}", CellGlyphs.drawsItself(codePoint))
      assertNull(CellGlyphs.armsOf(codePoint))
    }
  }

  /** The block table and the box table answer different questions: no code point is in both. */
  @Test
  fun theBoxTableAndTheBlockTableDoNotOverlap() {
    for (codePoint in FIRST_BOX..LAST_BOX) {
      assertNull("U+${codePoint.toString(16)} is box drawing", CellGlyphs.inkOf(codePoint))
    }
  }

  /** The cheap question the run walk asks per glyph agrees with the two tables it stands for. */
  @Test
  fun theRunWalksQuestionMatchesTheTables() {
    for (codePoint in 0..0x2FFFF) {
      val drawn = CellGlyphs.inkOf(codePoint) != null ||
        CellGlyphs.armsOf(codePoint) != null ||
        CellGlyphs.arcOf(codePoint) != null
      assertEquals("U+${codePoint.toString(16)}", drawn, CellGlyphs.drawsItself(codePoint))
    }
  }

  /** Every code point of the class draws something, except the four diagonals. */
  @Test
  fun everyCodePointOfTheClassDraws() {
    for (codePoint in FIRST_BOX..LAST_BOX) {
      if (codePoint in FIRST_DIAGONAL..LAST_DIAGONAL) continue
      assertTrue("U+${codePoint.toString(16)}", CellGlyphs.drawsItself(codePoint))
    }
  }

  /** A name's arms, as the group grammar states them: each group is arms plus an optional weight. */
  private fun armsNamed(name: String): BoxArms {
    val arms = MutableList(ARM_COUNT) { ArmWeight.NONE }
    var lastWeight = ArmWeight.NONE
    for (group in groupsOf(name)) {
      val weight = weightOfGroup(group, lastWeight)
      lastWeight = weight
      apply(group, weight, arms)
    }
    return BoxArms(up = arms[UP_ARM], right = arms[RIGHT_ARM], down = arms[DOWN_ARM], left = arms[LEFT_ARM])
  }

  /** The name's groups: the prefix, the dash pattern and the word ARC carry no arm. */
  private fun groupsOf(name: String): List<String> {
    val withoutPrefix = name.removePrefix("BOX DRAWINGS ")
    val withoutDashes = withoutPrefix.replace(Regex("\\b(TRIPLE|QUADRUPLE|DOUBLE) DASH\\b"), "")
    val withoutArcs = withoutDashes.replace("ARC ", "")
    return withoutArcs.split(" AND ")
  }

  private fun weightOfGroup(group: String, lastWeight: ArmWeight): ArmWeight {
    val trimmed = group.trim()
    val words = trimmed.split(" ")
    return words.firstNotNullOfOrNull(::weightOf) ?: lastWeight
  }

  /** One group's arms at its weight; a group without one inherits the previous group's. */
  private fun apply(group: String, weight: ArmWeight, arms: MutableList<ArmWeight>) {
    val trimmed = group.trim()
    for (word in trimmed.split(" ")) for (arm in armsOfWord(word)) arms[arm] = weight
  }

  private fun weightOf(word: String): ArmWeight? = weights[word]

  /** The arms a group's word names, in [BoxArms]'s own order. */
  private fun armsOfWord(word: String): IntArray = armsByWord.getOrElse(word) { noArms }

  private val weights: Map<String, ArmWeight> = mapOf(
    "LIGHT" to ArmWeight.LIGHT,
    "SINGLE" to ArmWeight.LIGHT,
    "HEAVY" to ArmWeight.HEAVY,
    "DOUBLE" to ArmWeight.DOUBLE,
  )

  private val armsByWord: Map<String, IntArray> = mapOf(
    "UP" to intArrayOf(UP_ARM),
    "RIGHT" to intArrayOf(RIGHT_ARM),
    "DOWN" to intArrayOf(DOWN_ARM),
    "LEFT" to intArrayOf(LEFT_ARM),
    "VERTICAL" to intArrayOf(UP_ARM, DOWN_ARM),
    "HORIZONTAL" to intArrayOf(LEFT_ARM, RIGHT_ARM),
  )

  private val noArms: IntArray = intArrayOf()

  private companion object {
    const val FIRST_BOX = 0x2500
    const val LAST_BOX = 0x257F
    const val FIRST_ARC = 0x256D
    const val FIRST_DIAGONAL = 0x2571
    const val LAST_DIAGONAL = 0x2573

    /** One weight per arm: up, right, down, left. */
    const val ARM_COUNT = 4
    const val UP_ARM = 0
    const val RIGHT_ARM = 1
    const val DOWN_ARM = 2
    const val LEFT_ARM = 3
  }
}
