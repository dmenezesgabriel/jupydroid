package com.jupydroid.app.domain.model

/**
 * A terminal tool a Space's Settings can list, probe and install - a [CatalogEntry] whose
 * consumer is the Space's terminal.
 *
 * The fields are the contract's: [id] keys the shipped install script, [executable] is the file
 * `command -v` finds on the Space's PATH and `--version` answers for, [name] is what a person
 * reads, and [requiredVersion] is null where the terminal checks presence alone, as the Colab
 * CLI does.
 */
data class TerminalTool(
  override val id: String,
  override val name: String,
  override val executable: String,
  override val whatItAdds: String,
  override val installable: Boolean = true,
) : CatalogEntry {
  override val requiredVersion: CatalogVersionRange? = null

  /** Who runs the tool: the terminal the person types the command into. */
  override val consumerName: String = "a terminal"
}

/**
 * The terminal tools the app offers to install, in the order the Tools section lists them. A tool
 * joins only after its install and commands have run on the tablet.
 */
val TERMINAL_TOOL_CATALOG: List<TerminalTool> = listOf(
  TerminalTool(
    id = "google-colab-cli",
    name = "Colab CLI",
    executable = "colab",
    whatItAdds = "google-colab-cli 0.8.1 and its Python dependencies through pip, the Space " +
      "keyring plugin, and openssh-client when absent - about 19 MiB",
  ),
)
