package com.jupydroid.app.domain.model

/**
 * A POSIX shell a Space's terminals can run, a [CatalogEntry] whose consumer is the next terminal:
 * its [path] - where the executable lands inside the Space's root - is what terminado's
 * `shell_command` and the Space's `SHELL` are each given.
 *
 * A shell never has a [requiredVersion]: nothing it feeds asks `--version` the way a persona does,
 * so its probe is presence-only and [CatalogPresence.Incompatible] never answers for one.
 */
data class TerminalShell(
  override val id: String,
  override val name: String,
  override val executable: String,
  val path: String,
  override val whatItAdds: String,
  override val installable: Boolean,
) : CatalogEntry {
  override val requiredVersion: CatalogVersionRange? = null

  /**
   * Who the shell answers to: the terminal that would exec it. Unreachable while
   * [requiredVersion] is null - no shell's probe can answer Incompatible.
   */
  override val consumerName: String = "a new terminal"
}

/** The shell a Space's terminals open when none was picked, and when a pick falls back: `sh`'s id. */
const val DEFAULT_TERMINAL_SHELL: String = "sh"

/**
 * The shells a Space's terminals may run, in the order the section lists them. `sh` leads: the
 * image's own busybox applet, present in every Space and offered to the picker the same way an
 * installed `zsh` is - its probe simply never answers otherwise. A shell joins only after it has
 * run on the tablet - "works as the terminal's shell" is a measurement, not a claim.
 *
 * `zsh`'s packages are the Space's own package manager's, not an upstream clone: the v3.23/aarch64
 * index measures the three at about 12 MiB installed.
 */
val TERMINAL_SHELL_CATALOG: List<TerminalShell> = listOf(
  TerminalShell(
    id = "sh",
    name = "sh",
    executable = "sh",
    path = "/bin/sh",
    whatItAdds = "busybox's sh applet, shipped in every Space's image",
    installable = false,
  ),
  TerminalShell(
    id = "zsh",
    name = "zsh",
    executable = "zsh",
    path = "/bin/zsh",
    whatItAdds = "zsh 5.9, oh-my-zsh and zsh-autosuggestions through apk - about 12 MiB",
    installable = true,
  ),
)

/** The catalog's `sh` entry itself - the one every resolution falls back to. */
val DEFAULT_TERMINAL_SHELL_ENTRY: TerminalShell = TERMINAL_SHELL_CATALOG.first { it.id == DEFAULT_TERMINAL_SHELL }

/**
 * The shell a Space's next start runs: [stored] when the catalog knows it and [exists] says its
 * [TerminalShell.path] is on the Space's disk, else `sh`.
 *
 * One rule for the Settings field and the launch, so both name the same shell - [effectiveDefaultKernel]'s
 * contract verbatim: a stored pick `apk del` removed would otherwise reach the server as
 * `shell_command`, and a new terminal would exec a binary that is not there.
 *
 * ```
 * effectiveTerminalShell("zsh", exists = true).path    // "/bin/zsh"
 * effectiveTerminalShell("zsh", exists = false).path   // "/bin/sh"
 * ```
 */
fun effectiveTerminalShell(stored: String, exists: Boolean): TerminalShell {
  val entry = TERMINAL_SHELL_CATALOG.firstOrNull { it.id == stored }
  if (entry != null && exists) return entry
  return DEFAULT_TERMINAL_SHELL_ENTRY
}
