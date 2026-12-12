# ADR-0232 — A Space's persona manager loads behind the socket that answers, and the deferral is its own

Status: accepted
Date: 2026-12-12

## Context

A Space's **Run** returns when the server answers a request, not when it writes a file
([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)),
and the server it waits on imports every enabled extension package and runs each one's
`initialize()` **before** it binds: `ServerApp.initialize` calls `init_server_extensions` →
`ExtensionPackage._load_metadata` → `get_metadata` → `importlib.import_module`, then
`load_server_extensions` → `ExtensionApp.initialize()` (settings and handlers), and only then
`init_httpserver`; the bind is the loop's first callback and `_post_start` (which awaits
`ExtensionManager.start_all_extensions`) its second (usr/lib/python3.12/site-packages/
jupyter_server/serverapp.py, `.../jupyter_server/extension/manager.py`). Nothing is deferred and the
package offers no setting to defer it.

The persona manager is the last large import on that path. The server's own log names it:
`Extension package jupyter_ai_persona_manager took 0.8728s to import` (a warm start on `SM-X216B`
re-read it at 0.5484 s), against 0.02 s or less for each of the other eight packages. Its
`-X importtime` profile splits that into `base_persona` 0.507 s - which is `jupyterlab_chat` 0.183 s,
`jupyter_ydoc` 0.161 s and `pycrdt` 0.048 s inside it - `awareness_models` 0.131 s (pydantic),
`persona_manager` 0.033 s and `importlib_metadata` 0.022 s. `jupyterlab_chat` itself reports 0.0000 s
because the persona manager was the first to import it.

[ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md) took the MCP extension's
preparation off the loop with the runtime's own post-start hook;
[ADR-0227](0227-a-boots-target-is-the-ratio-it-was-opened-against.md) named this one as the next cost
and as "a second substitution of the kind ADR-0223 documents, with its own measurement and its own
decision".

## Decision drivers

- Readiness is an answered request, so the answer's latency is what is shortened.
- The runtime's documented `_start_jupyter_server_extension` hook exists for work that may run after
  the loop starts, and `Application.add_handlers` accepts routes at any time, so no new mechanism is
  needed.
- The link (`_link_jupyter_server_extension`) writes `ContentsManager.allow_hidden` and `hide_globs`
  into the `ServerApp`'s config, and `init_server_extensions` runs **before** `init_configurables`:
  deferring the link would leave those settings arriving after the `ContentsManager` is built, where
  they are silently dropped. Whatever is deferred must leave the link where it is.
- Chat is the surface at risk: its personas arrive from this extension.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Upstream's pre-bind import | Nothing edited | 0.55-0.87 s of every Run, on the path a person waits on |
| Defer **all** extension loading in `jupyter_server`, one mechanism for the class | Every package's import leaves the boot at once | The link configures the `ServerApp` before its configurables exist; deferred, the persona manager's `ContentsManager` settings are silently lost. It also leaves every extension's routes (`/git`, `/terminals`, `/api/chat/ws`) unanswered for the window, where this defers one extension's |
| Defer this extension's own heavy content behind the socket (**chosen**) | The link keeps its guarantee; the answer is served while the import runs; the window is this extension's routes alone | A substitution for an ordering upstream does not offer, so the image build gates it |
| A second process for the persona manager | The server loop never sees the load | A second interpreter's RAM and a second boot for a feature the app already waits on ([ADR-0080](0080-a-space-pre-starts-its-default-kernel-when-its-server-starts.md) is that price) |

## Decision

`tools/rootfs/persona_manager_deferred_load_patch.py` edits jupyter_ai_persona_manager 0.2.2's
`__init__.py` and `extension.py` at image build time, before the bytecode cache is written, and every
edit is gated on matching exactly once so a release that changes the file fails the build:

- `__init__.py` keeps `__version__` and the extension-points function and resolves its public names
  through PEP 562 `__getattr__`; `_jupyter_server_extension_points` imports `.extension` inside the
  function. The package import becomes the server-side app alone.
- `extension.py` drops its module-scope imports of the handlers, `PersonaManager` and the event
  schemas. Its `handlers` trait starts empty, its `persona_manager_class` trait is resolved on first
  use, and `initialize_settings` is empty before the bind. A new
  `_start_jupyter_server_extension` runs `asyncio.to_thread(_persona_runtime)` - the imports - then
  registers the handlers and runs upstream's settings body, written straight into the web app's
  settings because the pre-bind copy has already happened.
- The settings body's router task, once the router's chat-init observer is registered, replays
  `_on_router_chat_init` over `web_app.settings["chats_by_id"]` (jupyterlab_chat's live map). A chat
  that connected during the load reached the router before this extension's observer existed, and
  would otherwise carry no personas for its lifetime.
- `_link_jupyter_server_extension` is untouched.

`tools/rootfs/server_serves_during_persona_load_probe.py` gates it at image build time, after the
strip: it starts the image's own `jupyter_server` with the image's config at DEBUG, asks
`api/status`, and fails unless the first `200 GET /api/status` sits on an earlier line than
`Registered jupyter_ai_persona_manager server extension` - the line upstream writes at the end of
`initialize_settings`. Unpatched, that line is written before the socket is bound, so no answer can
precede it; that is the probe's red, run against an image built before this change (registration
line 60, first answer line 95).

The probe's pieces were measured before the decision: `Application.add_handlers` inserts its rule
before the default one at any time (tornado/web.py `add_handlers`, routing.py `add_rules`), the
runtime's hook is `ExtensionPoint._get_starter` → `app._start_jupyter_server_extension`
(extension/manager.py), and the hook is awaited from `_post_start`, after the bind.

## Consequences

- The persona manager's import no longer precedes the answer. On `SM-X216B`, five warm Stop-then-Run
  starts through `scripts/warm-start-driver.sh` read **3104 ms** median before the change
  (2999 / 3676 / 3104 / 3197 / 2933) and **2603 ms** after it (3091 / 2488 / 2505 / 2657 / 2603) -
  501 ms, 16.1 % - with the same build installed and the pair read on the same flow. The server's
  own log on the after series puts `Extension package jupyter_ai_persona_manager took 0.0044s to
  import` where the before series read 0.5484 s, and `scripts/read_boot_order.py` reads the first
  `200 GET /api/status` on line 88 against the registration on line 94: `the socket answered before
  the persona manager registered`.
- The chat stack the persona manager used to pay for is paid by the next package pre-bind:
  `jupyter_ai_router took 0.2101s to import` on the after series, where it read 0.0232 s before, and
  `jupyterlab_chat` still reads 0.0000 s. That residue is the next cost of the same boot, not this
  item's.
- `/api/ai/*` answers 404 for the window between the answer and the load's completion - 3.2 s on the
  measured start (12:29:25.660 to 12:29:28.879), longer than the import because the loop is busy with
  the other extensions' hooks - as the MCP port already binds after the answer;
  `page_config_data["jupyter_ai_default_persona"]` and the persona event schemas land at the end of
  that window. The app draws its surfaces natively and fetches no page then, and the chat replay makes
  a chat opened inside the window carry its personas once the load finishes.
- A failed deferred load is logged by `ExtensionManager.start_extension` and the server serves with
  no personas, as a failed `MCPServer(...)` leaves the MCP port without tools.
- The bundled rootfs version moves to 31, so an existing Space re-extracts its image on its next
  start; `/usr/local` and the apk packages survive that
  ([ADR-0231](0231-a-space-owns-its-usr-local-and-apk-restores-what-it-recorded.md)) - on the demo's
  tablet the Chat harness under `usr/local/bin` was still installed after the swap.

**This forbids** moving `_link_jupyter_server_extension` behind the bind, and any second deferral of
this same load: one substitution, documented here, gated by the probe.
