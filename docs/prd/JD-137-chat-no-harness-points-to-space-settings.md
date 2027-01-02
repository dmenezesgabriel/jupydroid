# JD-137 — Chat with no harness installed points directly to Space Settings

Milestone: `M4` · State: in-progress · Depends on: — · Closes: `GAP-201` · Item: `JD-137`

## Outcome

Opening an empty chat in a Space where no ACP harness is installed explains why the composer is
disabled and offers one button that lands on that Space's Harnesses section in Space Settings.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | While the chat is still opening (`ChatReading.Opening`) nothing new is claimed; the empty state appears only once the open transcript says the Space lists no agent persona. Reconnecting keeps drawing the last transcript and its own notice. |
| Empty (with actionable CTA) | An empty chat whose transcript lists no persona shows "No chat harness installed", a sentence saying the Space has no ACP harness and the harness is installed in Space Settings under Harnesses, then the Space is run again, and one "Open Space Settings" button (tag `chat-no-harness-settings`, resource id `chat-no-harness-settings`). Activating it asks first when the Space runs: a confirmation names the Space ("Stop <Space name> to open its Settings?") and says running kernels and terminals will end, with "Stop and open Settings" and "Cancel". Cancel leaves the Space running and stays in Chat; confirming leaves the workspace through the dirty-document gate, stops the running Space (Settings is only offered for a stopped Space, ADR-0168), and opens that Space's Space Settings dialog scrolled to its Harnesses section. A stopped Space skips the question. |
| Error (cause + recovery / retry) | A chat that fails to open or a refused question keeps today's error text (`ChatReading.Failed`); the no-harness state is not shown in place of an error. A failed stop after confirming leaves the Spaces home's own refusal line and keeps the Space's settings closed rather than opening a dialog for a running Space. |
| Success | When the Space's server lists a persona, the transcript's agent list is non-empty, the empty state is absent, the agent chip (or "Choose agent" for several) is offered as today, and a chat with messages still draws its messages regardless of harness presence. |
| Persisted after kill & relaunch | Nothing new is stored: the empty state is derived from the live server's persona list each time the chat opens. The `.chat` file made by New chat persists, so after kill/relaunch, Run, Open and opening that chat the same empty state returns while no harness is installed. |
| Layouts & accessibility | Phone (one pane) and tablet at two panes (landscape) and one pane (portrait) draw the state in the Chat panel's body: centred title, wrapping body, and a full-word button that fits the pane. Light and Dark use Material type and colour roles (no literal colours). TalkBack reads the heading, body and the button's usable name "Open Space Settings"; the button reserves a 48dp minimum touch target in layout. The composer frame is untouched — `JD-150` owns that. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Run on the arm64 tablet (`SM-X216B`, `R9XX6051KZZ`) on a fresh scratch Space with no harness
installed; no Install is pressed and no harness is signed in.

1. Build and install `app-debug.apk` with `adb install --no-incremental -r`; launch.
2. Create a scratch Space (New Space → name → Create), wait for extraction, tap Run, then Open.
3. Open the Chat panel (at two panes tap the rail's Chat; at one pane More → Chat), tap New chat.
4. The open chat shows "No chat harness installed", the explanation naming Space Settings →
   Harnesses, and the "Open Space Settings" button with the composer disabled below.
5. Tap "Open Space Settings". The Spaces home is shown, the scratch Space is Stopped, and its
   Settings dialog is open with the Harnesses section on screen (OpenCode and Claude rows).
6. Dismiss the dialog (Cancel/Back); the home still lists the scratch Space stopped.
7. Kill and relaunch the app, Run the scratch Space, Open it, Chat → open the persisted untitled
   chat: the same no-harness empty state and button return. Repeat in Light and Dark, and in
   portrait one-pane on the tablet.
8. Delete the scratch Space when finished.

The item is not `shipped` until this has been run on the tablet, with screenshots, UI dumps and
`maestro.log` captured locally under `evidence/<flow-name>/` (never committed, ADR-0132) and
every demo step's observed result recorded in the commit body.

## Who else implements this

**Every reference gets a row, including the ones that do not have it.**

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | The core tree at the pinned SHA contains no chat package or chat-harness surface; chat lives in the separate `jupyter-chat` extension. |
| `vscode` | FULL | `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff src/vs/workbench/contrib/chat/browser/viewsWelcome/chatViewWelcomeController.ts`, `src/vs/workbench/contrib/chat/browser/chatSetup/chatSetup.ts`, `src/vs/sessions/contrib/chat/browser/noAgentHostEmptyState.ts` | A chat welcome view renders a title/message whose first command link becomes a button, and an empty state for no agent host names the command to run; chat setup installs/enables the provider in-product. |
| `vscode-jupyter` | ABSENT | `f01d80ca0aa0dfdfa1d2e10a08943e12b776d155 src/notebooks/controllers` | Its install prompts install Python packages or kernelspecs for a notebook, not a chat agent harness; its tree has no chat empty-state pointer. |
| `intellij-community` | ABSENT | — | The community tree at the pinned SHA (truncated GitHub tree read) contains no in-tree chat panel or agent-harness installer entry point. |
| `termux-app` | ABSENT | `termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4 app/src/main/java/com/termux/app/TermuxInstaller.java` | Termux installs its own bootstrap on first run; it has no chat panel or agent pointer. |
| `winlator` | PARTIAL | `winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40 installable_components/` | Ships installable graphic components beside a container, but no chat and no agent-harness pointer. |
| the shipped rootfs | PARTIAL | `app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst` | Ships `jupyter-ai-persona-manager` and `jupyter-ai-acp-client` with no ACP harness binary; the persona manager logs that no personas are available and `persona-controls.tsx` hides its toolbar when the persona list is empty. |

**Count:** 0 of 7 ship a chat panel with a pointer straight to that Space's harness installer; VS Code
is the only one with an in-product setup pointer for its chat provider. The persona UI upstream
hides itself when no persona loads (`jupyter-ai-persona-manager@d5ed04b src/persona-controls.tsx`),
which is the behaviour `GAP-201` measures in our panel; a pointer is ours to add.

## Implementation inventory

### `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff`

| Concern | Files |
|---|---|
| Domain model | `src/vs/workbench/contrib/chat/common/constants.ts` (chat locations, provider ids) |
| Port / protocol | no network port: setup calls the extension management and authentication services |
| Adapter | `src/vs/workbench/contrib/chat/browser/chatSetup/chatSetup.ts`, `chatSetupController.ts` |
| UI entry point | `src/vs/workbench/contrib/chat/browser/viewsWelcome/chatViewWelcomeController.ts`, `src/vs/workbench/contrib/chat/browser/chatSetup/chatSetupContributions.ts` |
| Persisted state | none for the empty state; the provider entitlement is the source of truth |
| Empty / error / loading states | welcome view descriptors with `when` clauses (`chatViewsWelcome.ts`, `chatViewsWelcomeHandler.ts`); no-agent-host empty state (`src/vs/sessions/contrib/chat/browser/noAgentHostEmptyState.ts`) |
| Accessibility specifics | the welcome part renders the first Markdown command link as a real button; the empty state sets an aria-label on its root |
| Edge cases it handles | providers that are disabled globally or by workspace are re-enabled by setup (`chatSetup.ts`) |

### `jupyter-ai-persona-manager@d5ed04b`

| Concern | Files |
|---|---|
| Domain model | `jupyter_ai_persona_manager/awareness_models.py` |
| UI entry point | `src/persona-controls.tsx` |
| Empty / error / loading states | `persona-controls.tsx`: a loading placeholder while the persona list is pending, then `null` (renders nothing) once ready with no personas |
| Server rule | `jupyter_ai_persona_manager/persona_manager.py`: `PersonaRequirementsUnmet` skips a persona whose harness is absent; `/refresh-personas` re-runs the loads |

**Where two references disagree:** VS Code points the person at an in-product setup action
(welcome command link / setup controller), while the Jupyter stack's persona toolbar hides itself
and leaves the composer inert. We follow VS Code's principle (an empty chat says why and offers
the action) on the Jupyter stack's surface, because our composer is already visible and disabled
and the install lives in Space Settings.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the pointer leads | VS Code → in-product chat setup wizard; jupyter-ai → nothing | A new install route duplicates the existing Harnesses catalog, its probes and its stopped-Space requirement (ADR-0168) | Reuse Space Settings' Harnesses section; the button leaves the workspace and opens that dialog with Harnesses brought into view. No new route system. |
| Running Space vs install scope | VS Code installs while running; our ADR-0168 → stopped Spaces only because personas are cached per server process | Leaving a running Space's Settings disabled would stop the pointer at a dead end, but stopping a running Space silently would end its kernels and terminals without warning; the dirty-document gate covers only unsaved files | The pointer asks first in a confirmation naming the Space and that running kernels and terminals will end; Cancel stays in Chat and leaves everything running, and only "Stop and open Settings" stops that Space (through `SpacesViewModel.stop`, which also ends its language server) and opens Settings once stopped. The empty-state sentence says the Space must be run again after installing. |
| How the destination is reached | New `NavKey` route for Space Settings vs a hoisted request consumed by the home | A new route would duplicate the dialog's owner (`SpacesHomeScreen`) and its ViewModels | Hoist a one-shot `spaceSettingsRequest` in `MainNavigation`, routed through the existing dirty-gated leave (`MainAreaCloseGate.leaveWorkspaceThen`) and consumed by `SpacesHomeScreen`; the dialog opens with a `bringIntoViewRequester` on the Harnesses wrapper. |
| Where the empty state is detected | Chat list / separate harness probe vs the open chat's transcript | The list does not open a socket and has no persona list; the server already publishes personas in the chat transcript | In `ChatPanel`'s body: a new domain predicate on `ChatTranscript` (no listed personas and no shown messages) drives a `NoHarnessEmptyState` composable; `JD-150` keeps the composer framing. |
| Who knows how to leave the workspace | Extension calls the shell directly vs an outcome port on `SidePanelHost` | A raw back-stack call would bypass the dirty-document gate | Add `SpaceHarnessInstallerOpener` to `SidePanelHost`, built in `rememberContributionHost`; the host owns leaving, stopping and the Settings request. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Detecting no harness | `ChatTranscript.agentPersonas` empty from the server (`extensions/ai/src/main/java/com/jupydroid/extensions/ai/domain/ChatTranscript.kt`); `ChatControl.chatControls` returns no chip; `ChatPanel.QuestionField(enabled = agent != null && read)` disables the composer | `vscode@3f3380c` `chatViewsWelcomeController.ts` shows a welcome when the delegate says so | present but partial: we know the agent is absent but say nothing |
| Explaining why and offering action | none | `vscode@3f3380c` `noAgentHostEmptyState.ts`, `chatSetup.ts` | absent |
| Harness installer screen | `SpaceSettingsDialog` + `CatalogInstallsSection` (`app/src/main/java/com/jupydroid/app/ui/spaces/`) reachable only from a stopped row on the Spaces home | `vscode@3f3380c` setup controller opens its flow in place | present but unreachable from Chat |
| Crossing from workspace to Space Settings | none; `leaveWorkspace` drops the stack, `SpacesHomeScreen` owns `configuring` locally | — | absent |
| Empty-state domain predicate | none; tests cover `chatControls` returning empty when no personas | — | absent |

## Deviations

A Space's harness can only be installed while it is stopped (ADR-0168), so the button asks before
stopping a running Space and stops it only on confirmation, rather than installing live or ending
its kernels and terminals silently. The empty state states the run-again step. Unlike VS Code's
in-panel setup wizard, the button leaves the workspace for the existing Spaces home dialog; no
installer UI is duplicated inside Chat.

## Open decisions

None required before this item: the destination, the running-Space stop and the workspace-to-home
hand-off are decided above from the existing code and ADR-0168; whether `JD-150` reframes the
composer around this state is that item's scope.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — (extension domain: `extensions/ai/src/main/java/com/jupydroid/extensions/ai/domain/ChatTranscript.kt`) |
| `domain/port` | — |
| `extension-api` | `extension-api/src/main/java/com/jupydroid/extension/api/SpaceHarnessInstallerOpener.kt`, `SidePanelHost.kt` |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `extensions/ai/src/main/java/com/jupydroid/extensions/ai/ui/NoHarnessEmptyState.kt`, `ChatPanel.kt`, `ChatsPanel.kt`, `AiExtension.kt`; `app/src/main/java/com/jupydroid/app/ContributionHost.kt`, `Navigation.kt`, `WorkspaceChrome.kt`, `ShellSidePane.kt`, `WorkspaceDestinations.kt`, `ui/shell/MainAreaCloseGate.kt`, `ui/spaces/StopSpaceForSettingsDialog.kt`, `ui/spaces/SpaceSettingsStep.kt`, `ui/spaces/SpacesHomeScreen.kt`, `ui/spaces/SpaceSettingsDialog.kt` |
| `di/AppContainer` | — |
| unit tests | `extensions/ai/src/test/java/com/jupydroid/extensions/ai/domain/ChatTranscriptTest.kt` |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/ui/shell/ChatNoHarnessTest.kt`, `app/src/androidTest/java/com/jupydroid/app/ChatNoHarnessNavigationTest.kt` |
| `.maestro/` flow + `scripts/` driver | `.maestro/chat-no-harness-*.yaml`, `scripts/chat-no-harness-driver.sh` |

Every port gets a `Fake…` in `data/fake/`, which is also what `AppContainer` defaults to. No new
port is added.

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [ ] T1 — write this PRD and set the backlog row to `in-progress`. Commit `docs(prd): chat with no harness points to Space Settings`.
- [ ] T2 — JVM test for `ChatTranscript`'s no-harness predicate (empty, no personas → true; messages or a persona → false); Compose instrumented tests for the labelled button, its 48dp target, and the host callback; instrumented navigation tests that a running Space asks before stopping (Cancel keeps it running in Chat), confirming stops it and lands on Space Settings at Harnesses, and a stopped Space skips the dialog. Empty-state UI, stop confirmation, and host opener. Commit `feat(chat): an empty chat with no harness points to Space Settings`.
- [ ] T3 — Maestro flow and driver on a fresh scratch Space, including the running-Space confirmation (Cancel keeps it running, Confirm lands on Harnesses); view every frame in both themes and portrait; delete the scratch Space. Then flip the row to `shipped` and delete this PRD (ADR-0001). Commit `docs(backlog): JD-137 ships, chat with no harness points to Space Settings`.

## Out of scope

- Framing the composer when a chat has no conversation — `JD-150`.
- Installing or signing in to a harness live in the Chat panel; ADR-0168 keeps installs in stopped
  Spaces.
- Changing the harness catalog or adding new harnesses (`JD-083`).
- Showing the pointer on the Chat list before any chat is opened: the persona list is only known
  once a chat's transcript is open.
