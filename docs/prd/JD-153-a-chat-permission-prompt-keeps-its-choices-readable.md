# JD-153 — A Chat permission prompt keeps every choice readable, and a question asked while it waits is kept

Milestone: `M13.5` · State: open · Depends on: — · Closes: GAP-244

## Outcome

An agent's permission request in Chat can be read and answered at any width — the command wraps,
each choice keeps its label on one line and a face a finger can hit, and the choice already taken is
named where it can be read — and a question typed while a request waits is queued with its `N queued`
pill instead of being sent into the turn that is waiting, which cancels it.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | A call that has just asked draws its command and "└─ Allow?" with one button per option, each readable and ≥48 dp, at the panel's width before anything is pressed |
| Empty (with actionable CTA) | No call waiting: no options row, no `N queued` pill |
| Error (cause + recovery / retry) | A refused choice re-enables the option it was refused for, and the chat reads the failure; the queue keeps its question |
| Success | The chosen option is named on one line under the command (`- Always allow`), the row's mark becomes ✓ or ✗, and a queued question is asked once no call waits |
| Persisted after kill & relaunch | The queue is already kept per chat (`QueuedQuestionsStore`); the prompt itself is the server's state and comes back with the transcript |
| Layouts & accessibility | side panel (≈360–430 dp) · `.chat` tab (wide) · light/dark · TalkBack names each option by the agent's own label · 48 dp targets |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Run on `SM-X216B` (the kernel and the agent live in a Space's server, arm64 only).

1. Landscape, two panes, base Space, opencode installed in base. Chat → New chat.
2. Ask: "Run `ps aux 2>/dev/null | grep -i ipykernel | head; echo --- logs ---; find jupyter -name '*.log'`
   with your bash tool, then answer with only what it printed."
3. Wait for "Allow?" — screenshot and UI dump. All three choices are readable, each on one line.
4. While it waits, send "is it working?" — a pill reads `1 queued`, and the request is still waiting.
5. Tap "Always allow" — the call runs, the row reads `- Always allow` on one line, and the queued
   question is asked and answered.
6. Move the chat to a tab (`.chat`) and repeat 2–5 at the tab's width — the same readable choices.
7. Kill and relaunch, reopen the chat: the transcript still shows the resolved row.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | a notebook app; chat and permissions are jupyter-ai's |
| `jupyter-chat-components` | FULL | `src/components/grouped-tool-calls.tsx` (`PermissionButtons`, `PermissionLabel`), `style/base.css` (`.jp-ai-tool-call-permission-buttons`, `.jp-ai-tool-call-item-title`) | the options are their own `display:flex; flex-wrap:wrap` row beneath the call's summary, with the title at `flex:1`; the chosen option is a `- name` span inside the title |
| `jupyter-ai-acp-client` | FULL | `jupyter_ai_acp_client/default_acp_client.py` (`request_permission`, `prompt_and_reply`) | the request waits on a future while `prompt_and_reply`'s lock is held; a new prompt first calls `_cancel_pending_work`, so a question sent behind an unanswered request cancels the turn holding it |
| `jupyter-chat` | PARTIAL | `packages/jupyter-chat/src/components/messages/message-queue.tsx` | a question asked while a bot answers waits in a queue with its own pills; nothing holds a queue behind a permission |
| `vscode` | PARTIAL | `src/vs/workbench/contrib/chat/common/chatService/chatServiceImpl.ts` (`processNextPendingRequest`), chat confirmation widgets | pending requests are queued one at a time; a tool's confirmation is its own widget with its own buttons |
| `vscode-jupyter` | ABSENT | — | cells, not agents |
| `intellij-community` | ABSENT | — | no ACP chat client |
| `termux-app` | ABSENT | — | a terminal, no chat |
| `winlator` | ABSENT | — | containers, no chat |
| the shipped rootfs | PARTIAL | `usr/lib/python3.12/site-packages/jupyter_ai_acp_client/default_acp_client.py` | transcribes the ACP client above |

**Count:** 3 of 9 implement it, and only jupyter-chat-components implements the prompt itself. The
reference has the same shape we transcribed — an options row beneath the call — so our divergence is
in the Compose layout, not in the model.

## Implementation inventory

### jupyter-chat-components@992c6fb9ae7c396a71397f9056a123b8e8f439b0

| Concern | Files |
|---|---|
| Domain model | `src/token.ts` (`IToolCallsEntry`, `ToolCallPermissionDecision`) |
| Port / protocol | ACP `session/request_permission` through the extension above |
| Adapter | — (the component is called by the chat extension) |
| UI entry point | `src/components/grouped-tool-calls.tsx` (`ToolCallRow`, `PermissionButtons`, `PermissionLabel`) |
| Persisted state | the call's metadata on the message (server side) |
| Empty / error / loading states | `PermissionButtons` returns null when no option waits; a failed decision logs and re-enables |
| Accessibility specifics | none: a `button` with the option's own name and the `kind` as its `title` |
| Edge cases it handles | diffs beside a pending permission; a resolved call names the chosen option |

### jupyter-ai-acp-client@0.3.3 (in the shipped rootfs)

| Concern | Files |
|---|---|
| Domain model | `ToolCallState`, `PermissionOption` |
| Port / protocol | `request_permission` awaits a future the frontend resolves |
| Adapter | `default_acp_client.py` |
| UI entry point | none — the frontend draws it |
| Persisted state | the tool call's metadata, flushed to Yjs |
| Empty / error / loading states | a prompt whose session vanished raises |
| Accessibility specifics | — |
| Edge cases it handles | `request_permission` with no prior `ToolCallStart` |

**Where the two disagree:** the reference names the chosen option *inside* the title's own block
(`<span> - {name}</span>`), which wraps as text; ours draws it as a second Compose `Text` in the same
`Row` as the command, where the command has already taken the row's width. That disagreement is the
decision: the chosen name must not share the command's line width.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the chosen option goes | jupyter-chat-components → inline `- name` span in the title block; ours → a sibling `Text` in the command's `Row` | inline folds the name into the command's own wrapping and loses a node a test can name; a sibling needs a width that the command cannot take | keep two nodes, and give the command the flexible width (`weight`) so the name keeps its own |
| How the options are laid out | react → `flex-wrap` row; ours → Compose `FlowRow` | a wrapping row reads best at both widths but must be measured against the container, never against what the command left | the options get their own block below the call, filled to the panel's width, one label never wrapped |
| A question asked while a request waits | jupyter-ai → the new prompt cancels the pending work; jupyter-chat → queued only while a bot writes | cancelling loses the user's permission and the turn; holding keeps both but delays the question by one answer | hold: a call waiting on the user means the question waits, as a bot writing already does |
| Where "a call waits" is read | transcript field, or a per-call check in the queue | a field duplicates derived state; a check keeps one source | a transcript property the queue asks, next to `agentWriting` |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The options row | `extensions/ai/src/main/java/com/jupydroid/extensions/ai/ui/ToolCallRows.kt` (`PermissionButtons`, a `FlowRow`) | `jupyter-chat-components@992c6fb src/components/grouped-tool-calls.tsx` | present but partial: it is drawn below the call, yet at a long command the options are squeezed to one character |
| The chosen option | same file (`ChosenName`, the command `Row`'s third child) | same (`PermissionLabel`) | present but broken: it shares the command's width and is left ~0 |
| Answering a waiting call | `AgentChat.choose` → `OkHttpAgentChat` POST `ai/acp/permissions` | `default_acp_client.py` | complete |
| A question behind a waiting call | `extensions/ai/src/main/java/com/jupydroid/extensions/ai/domain/QuestionQueue.kt` | `default_acp_client.py` `prompt_and_reply`; `jupyter-chat` `message-queue.tsx` | absent: `due` knows only `agentWriting`, so the question is asked and the turn is cancelled |

## Deviations

* The reference's confirmation is a desktop widget; a finger has no hover, so every option is always
  drawn, as our row already does.
* We hold the queue where the reference cancels: a phone user typing after a stalled turn cannot see
  the agent's request was answered by cancelling it, and losing the request costs more than the wait.

## Open decisions

* Whether a resolved call's name reads better inline with the command or on the line below it. The
  test fixes only that it is on one line, so either shape passes; the earlier capture shows it on the
  command's own block, which is where it stays.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `extensions/ai/src/main/java/com/jupydroid/extensions/ai/domain/ChatTranscript.kt` (`awaitingChoice`), `.../domain/QuestionQueue.kt` (`due`) |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `extensions/ai/src/main/java/com/jupydroid/extensions/ai/ui/ToolCallRows.kt` |
| `di/AppContainer` | — |
| unit tests | `extensions/ai/src/test/java/com/jupydroid/extensions/ai/domain/QuestionQueueTest.kt` |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/ui/shell/ChatSidePanelTest.kt`, `.../ChatQueuedQuestionsTest.kt` |
| `.maestro/` flow + `scripts/` driver | `.maestro/chat-permission-reads-at-any-width.yaml`, `scripts/chat-permission-reads-driver.sh` |

## Tasks

- [x] T1 — the panel lays a waiting call's options out under a long command: red test at the panel's
      width and the tab's, every label on one line with a ≥48 dp face, and the resolved name on one
      line, printing the bounds that name the cause.
- [x] T2 — the fix the bounds call for: the command keeps a flexible width, the options own theirs.
- [x] T3 — a question asked while a call waits is queued: `ChatTranscript.awaitingChoice` and
      `QuestionQueue.due`, JVM test first, then the panel's `1 queued` pill in an instrumented test.
- [x] T4 — the demo on the tablet, the flow and driver, the GAP entry's verdict, and the ship commit.

## Out of scope

* Drawing the tool call's diff or its payload; that is the row's own item.
* Any change to how the server holds a permission request (`jupyter_ai_acp_client` is the shipped
  rootfs's code, not ours).
* Orders 42–46's defects (stale kernel, `ipython` SIGSYS, pylsp environment, OpenCode's TUI, `pip`
  resolution): `JD-154`–`JD-158`.
