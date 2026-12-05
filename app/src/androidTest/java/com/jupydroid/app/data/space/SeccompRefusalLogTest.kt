package com.jupydroid.app.data.space

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * [seccompLogMark] and [seccompRefusalsSince] read only what a run appended.
 *
 * The Space's `tmp/sigsys.log` is shared by every Space process and append-only
 * (`tools/rootfs/sigsys_report.c`), so a refusal an earlier session wrote must not fail a later
 * test, while a line the test's own run writes must.
 */
@RunWith(AndroidJUnit4::class)
class SeccompRefusalLogTest {
  private val baseDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "seccomp-log")
  private val log = File(baseDir, "tmp/sigsys.log")

  @Before
  fun freshLog() {
    baseDir.deleteRecursively()
    log.parentFile!!.mkdirs()
  }

  @After
  fun removeLog() {
    baseDir.deleteRecursively()
  }

  @Test
  fun aMissingLogHasNoRefusals() {
    assertEquals(0L, seccompLogMark(baseDir))
    assertEquals(emptyList<String>(), seccompRefusalsSince(baseDir, seccompLogMark(baseDir)))
  }

  @Test
  fun aLineWrittenBeforeTheMarkIsInvisible() {
    log.writeText(STALE_REFUSAL)
    val mark = seccompLogMark(baseDir)

    log.appendText(TOLERATED_MBIND + "\n")

    assertEquals(emptyList<String>(), seccompRefusalsSince(baseDir, mark))
  }

  @Test
  fun aLineWrittenAfterTheMarkIsReturned() {
    log.writeText(STALE_REFUSAL)
    val mark = seccompLogMark(baseDir)

    log.appendText(TOLERATED_MBIND + "\n" + FRESH_REFUSAL + "\n")

    assertEquals(listOf(FRESH_REFUSAL), seccompRefusalsSince(baseDir, mark))
  }

  @Test
  fun aMarkPastTheEndReadsTheReplacedFile() {
    log.writeText(STALE_REFUSAL + "x".repeat(200) + "\n")
    val mark = seccompLogMark(baseDir)

    log.writeText(FRESH_REFUSAL + "\n")

    assertEquals(listOf(FRESH_REFUSAL), seccompRefusalsSince(baseDir, mark))
  }

  private companion object {
    const val STALE_REFUSAL = "SIGSYS seccomp-refused syscall=439 arch=0xc00000b7 at=0x770c05f894\n"
    const val TOLERATED_MBIND = "SIGSYS seccomp-refused syscall=235 arch=0xc00000b7 at=0x3f0003d6e0"
    const val FRESH_REFUSAL = "SIGSYS seccomp-refused syscall=99 arch=0xc00000b7 at=0x3f0005295c"
  }
}
