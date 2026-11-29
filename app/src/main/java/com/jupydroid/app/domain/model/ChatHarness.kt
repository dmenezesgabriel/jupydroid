package com.jupydroid.app.domain.model

/**
 * An agent CLI a Space's Chat can spawn, installable from the Space's settings: what the section
 * lists, probes and installs - a [CatalogEntry] whose consumer is the harness's ACP persona.
 *
 * The fields are the contract's: [id] keys the shipped install script, [executable] is the file
 * `command -v` finds on the Space's PATH and `--version` answers for, [name] is what a person
 * reads, matching the persona's own `defaults.name`, and [requiredVersion] is the persona's own
 * requirement - null where the persona checks presence alone, as claude's
 * `shutil.which("claude-agent-acp")` does
 * (`usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/claude.py` in the shipped
 * rootfs); opencode's also reads `--version` and refuses outside its range
 * (`.../acp_personas/opencode.py`).
 */
data class ChatHarness(
  override val id: String,
  override val name: String,
  override val executable: String,
  override val requiredVersion: CatalogVersionRange? = null,
  override val whatItAdds: String,
  override val installable: Boolean = true,
) : CatalogEntry {
  /** Who lists the harness and refuses a version outside [requiredVersion]: the Chat's personas. */
  override val consumerName: String = "the Chat"
}

/**
 * The harnesses the app offers to install, in the order the section lists them. An entry joins
 * only after that harness has run on the tablet - "compatible with the Chat" is a measurement,
 * not a claim.
 */
val CHAT_HARNESS_CATALOG: List<ChatHarness> = listOf(
  ChatHarness(
    id = "opencode",
    name = "OpenCode",
    executable = "opencode",
    requiredVersion = CatalogVersionRange(
      minimum = CatalogVersion(1, 0, 0),
      maximumExclusive = CatalogVersion(2, 0, 0),
    ),
    whatItAdds = "OpenCode 1.19.3, about 186 MiB; adds no runtime - the Space's python3 fetches the pinned build",
  ),
  ChatHarness(
    id = "claude-agent-acp",
    name = "Claude",
    executable = "claude-agent-acp",
    whatItAdds = "Node.js and npm through apk when absent, then " +
      "@agentclientprotocol/claude-agent-acp 0.97.0 - about 586 MiB",
  ),
)
