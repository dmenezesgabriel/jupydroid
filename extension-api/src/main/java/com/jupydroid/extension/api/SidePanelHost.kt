package com.jupydroid.extension.api

/**
 * What the shell tells a contributed panel about where it is drawn.
 *
 * jupyterlab-git reads the same two things from the app it is activated in: the file browser's path
 * and the server's connection settings (jupyterlab-git@b62a87b7 `src/index.ts`, `src/git.ts`).
 *
 * @param browsedDirectory the directory the explorer is showing, relative to the Space's workspace
 *   root, which is `""` - the same path the server's REST API takes.
 * @param server the entered Space's `jupyter_server`, or null when the Space has none to run, as
 *   on an ABI that ships no rootfs.
 * @param spaceId the entered Space's id, for what an extension keeps on the device for each Space rather
 *   than in its workspace, as VS Code keys its workspace storage by workspace (vscode@3f3380c
 *   `src/vs/workbench/contrib/chat/common/model/chatSessionStore.ts`, `workspaceStorageHome`).
 * @param markdown the renderer a markdown cell is drawn with, for what a panel shows as markdown.
 * @param notebookCells the open notebook's cells, for what a panel reads of the notebook or puts into
 *   it, as jupyter-chat's plugin is handed the notebook tracker its active-cell manager follows
 *   (jupyter-chat@2c224bc `packages/jupyterlab-chat-extension/src/index.ts`).
 * @param fileOpener opens a workspace file in the host's editor, for settings a panel keeps in a file
 *   the explorer does not list, as jupyter-ai keeps its MCP servers in `.jupyter/mcp_settings.json`.
 * @param harnessInstaller opens the entered Space's Settings at Harnesses, for a panel whose work
 *   needs a Chat harness installed and cannot reach the Spaces home itself.
 */
public data class SidePanelHost(
  public val browsedDirectory: String,
  public val server: SpaceServerEndpoint?,
  public val spaceId: String,
  public val markdown: MarkdownRenderer,
  public val notebookCells: NotebookCells,
  public val fileOpener: WorkspaceFileOpener,
  public val harnessInstaller: SpaceHarnessInstallerOpener,
)

/**
 * The entered Space's `jupyter_server`, asked for when a request is about to go out.
 *
 * A function rather than an address, because the server behind a Space is replaced when it stops
 * and starts again, with a new port and token; asking each time is what keeps an extension's
 * request from going to the server before.
 *
 * ```
 * val address = server.address()
 * Request.Builder().url(address.baseUrl + "/git/status").header("Authorization", "token ${address.token}")
 * ```
 */
public fun interface SpaceServerEndpoint {
  /** The running server's address, starting the Space's server if none is running. */
  public suspend fun address(): ServerAddress
}

/** Where a running `jupyter_server` listens, and the token it requires on every request. */
public data class ServerAddress(public val baseUrl: String, public val token: String)
