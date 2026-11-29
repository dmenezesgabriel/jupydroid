package com.jupydroid.app.domain.model

/**
 * A version three numbers deep, `X.Y.Z`, as an installable's `--version` prints one: the first
 * `\d+\.\d+\.\d+` the output carries, which is the only shape the ACP personas' requirement checks
 * read (`re.search(r"(\d+\.\d+\.\d+)", result.stdout)` in
 * `usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/opencode.py`, shipped in the
 * rootfs).
 *
 * Ordered numerically component by component, so `1.9.9` precedes `1.19.3` where a string compare
 * would not - the persona's own tuple comparison does the same.
 *
 * ```
 * CatalogVersion(1, 19, 3).toString()   // "1.19.3"
 * ```
 */
data class CatalogVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<CatalogVersion> {
  override fun compareTo(other: CatalogVersion): Int =
    compareValuesBy(this, other, CatalogVersion::major, CatalogVersion::minor, CatalogVersion::patch)

  override fun toString(): String = "$major.$minor.$patch"
}

/**
 * The versions of an installable its consumer accepts: `minimum` inclusive, `maximumExclusive` when
 * the consumer caps the line - opencode's `_check_opencode` refuses `v < (1,0,0)` or `v[0] >= 2`,
 * which for a three-component version is exactly `>=1.0.0,<2.0.0`.
 *
 * ```
 * CatalogVersionRange(CatalogVersion(1, 0, 0), CatalogVersion(2, 0, 0)).contains(CatalogVersion(1, 19, 3))  // true
 * ```
 */
data class CatalogVersionRange(val minimum: CatalogVersion, val maximumExclusive: CatalogVersion? = null) {
  fun contains(version: CatalogVersion): Boolean {
    val ceiling = maximumExclusive
    return version >= minimum && (ceiling == null || version < ceiling)
  }
}

/**
 * What a probe found of an installable in a Space - the answer a settings section draws, and the
 * same question the installable's consumer asks when it next runs: the persona's entry-point check
 * for a harness, the next terminal's `shell_command` for a shell.
 */
sealed interface CatalogPresence {
  /** `command -v` found no executable on the Space's PATH - the consumer's `which` check fails. */
  data object NotInstalled : CatalogPresence

  /**
   * Found, and everything the consumer's check requires holds. [version] is what a clean
   * `--version` printed, null when it printed no `X.Y.Z`.
   */
  data class Installed(val version: CatalogVersion?) : CatalogPresence

  /**
   * Found, but the consumer's check would refuse it: no readable in-range version where one is
   * required (`_check_opencode`,
   * `usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/opencode.py` in the shipped
   * rootfs). [version] is the trusted reading - null when `--version` failed or printed none.
   */
  data class Incompatible(val version: CatalogVersion?) : CatalogPresence
}

/**
 * Something a Space's settings can list, probe and - when [installable] - install, whatever kind of
 * software it is: the one contract `CHAT_HARNESS_CATALOG` and `TERMINAL_SHELL_CATALOG` both fill,
 * so a section that draws one kind draws the other.
 *
 * [id] keys the shipped install script the port serves under it; [executable] is the file
 * `command -v` finds on the Space's PATH and `--version` answers for; [name] is what a person
 * reads, matching the consumer's own name for it (a persona's `defaults.name`, a shell's binary).
 *
 * [requiredVersion] is the consumer's own requirement - null where the check is presence alone, as
 * claude's `shutil.which("claude-agent-acp")` does
 * (`usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/claude.py` in the shipped
 * rootfs) and as a shell's next `shell_command` does; opencode's also reads `--version` and refuses
 * outside its range (`.../acp_personas/opencode.py`). [consumerName] is who a refused version
 * matters to - "the Chat", "a new terminal" - so a row can say whose check the answer fails.
 *
 * [whatItAdds] is the plain summary a person reads before installing - the runtime the script
 * adds, the payload at its pinned version and the size measured on the tablet
 * (`ChatHarnessInstallProbeDeviceTest`,
 * `app/src/androidTest/java/com/jupydroid/app/data/space/ChatHarnessInstallProbeDeviceTest.kt`) -
 * shipped as data so the section never computes it.
 *
 * [installable] separates "the catalog offers its install" from "the image already ships it": a
 * `false` entry still lists and probes - its row answers whether the Space really has it - but
 * there is no script to expand or run.
 */
interface CatalogEntry {
  val id: String
  val name: String
  val executable: String
  val requiredVersion: CatalogVersionRange?
  val consumerName: String
  val whatItAdds: String
  val installable: Boolean
}
