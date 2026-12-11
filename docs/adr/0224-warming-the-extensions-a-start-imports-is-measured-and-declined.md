# ADR-0224 — Warming the extensions a start imports is measured and declined

Status: accepted
Date: 2026-12-11

## Context

A Space's **Run** returns on the first answered `GET api/status` ([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)),
and when the app's process starts it pre-reads `import jupyter_server.serverapp` in each installed
Space and throws the process away, so the page cache holds the image's Python before a Run reads it
([ADR-0081](0081-the-app-pre-reads-each-spaces-server-import-when-its-process-starts.md)). On
`SM-X216B` that Run - one Stop and one Run in one app process, five of them
(`scripts/warm-start-driver.sh`) - medians **3.42 s** from `starting jupyter_server for Space base`
to `jupyter_server listening on`.

What the pre-read does not warm is the extension packages a start imports next. The first Run after
the app's own relaunch, taken while nothing but that pre-read had read the image, medians **4.07 s**
over the same five captures - 0.65 s more - and the server's own log names what the extra carries:
`jupyter_ai_persona_manager` 0.676 s and `jupyterlab_git` 0.137 s to import, with the other seven of
the nine enabled packages under 0.06 s each.

The enabled set is the image's to name: `ServerApp.find_server_extensions` reads the
`jpserver_extensions` field of every config path's `jupyter_server_config.d` through
`ExtensionConfigManager` (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`), and each
wheel enables itself with its own file there.

## Decision drivers

- The wait that is judged is the one a Run makes, and its series is five Stop-then-Run pairs.
- What a repair costs counts as much as what it saves: nothing may be held after the pre-read, and
  launch is the busiest moment the app has ([ADR-0081](0081-the-app-pre-reads-each-spaces-server-import-when-its-process-starts.md)'s
  second criterion).
- The enabled set must not be copied into the app. A list fixed in Kotlin would leave an extension
  the image gains unwarmed, or one it disables warmed, with nothing on screen saying so.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave the pre-read on `jupyter_server.serverapp` | Nothing to keep in step; no launch work added | The first Run after a relaunch reads the extensions cold: 4.07 s against 3.42 s |
| Name the nine packages in Kotlin | One string, and no import of jupyter_server's manager | The list drifts from the image it describes |
| Ask jupyter_server which are enabled and warm them all | The image names the set; one command; ADR-0081's mechanism unchanged | 2.2 s of extra launch work, for a gain the Run's series does not show (measured below) |
| Defer the persona manager's import the way the MCP extension's is ([ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md)) | Takes 0.676 s of *execution* off the answer path, which no read can | A second deferral, for a different load, and its own decision to record |

## Decision

The pre-read keeps warming `jupyter_server.serverapp` alone. Warming every enabled extension package
was built, proved on the device and measured, and it is **not** adopted: it moves the Run's own
series by 5 ms and buys 0.30 s on a path that series does not measure, for 2.2 s of extra launch
work. The pre-read executes each package's module-level code and throws it away - that is what a
read warms - so its cost is real work, not just a bigger cache.

The measurement, on `SM-X216B`, five runs a side through `scripts/warm-start-driver.sh` (one Stop
and one Run per run, each side's installed APK digested first), the change being one command in
`ServerImportPreReader`:

```python
import jupyter_server.serverapp
from jupyter_core.paths import jupyter_config_path
from jupyter_server.extension.config import ExtensionConfigManager
import importlib

enabled = ExtensionConfigManager(read_config_path=jupyter_config_path()).get_jpserver_extensions()
for name, is_enabled in enabled.items():
    if is_enabled:
        importlib.import_module(name)
```

| Reading | `serverapp` alone | every enabled extension |
|---|---:|---:|
| the flow's Stop-then-Run pair | 3439 / 3420 / 3303 / 3851 / 3413 ms, median **3420** | 3767 / 3398 / 3399 / 3425 / 4304 ms, median **3425** |
| the first Run after the app's relaunch | 4223 / 4355 / 4073 / 3591 / 4021 ms, median **4073** | 4185 / 4026 / 3653 / 3769 / 3723 ms, median **3769** |
| the pre-read's own elapsed time | 5223 / 7623 / 4755 / 4087 / 5648 ms, median **5223** | 5445 / 8027 / 7121 / 7423 / 7530 ms, median **7423** |

A device test proved the command loads all nine enabled packages (every one absent before the
change, present after, `nbdime` arriving through `jupyterlab_git`'s import as a library although its
own server extension is disabled). It is not kept either: it asserted a command the app does not run.

## Consequences

- The first Run after a relaunch still pays the extensions' reads, about 0.65 s of the 4.07 s above.
  The 0.30 s the widened pre-read recovered there is real - each side's own first Run against its
  warm Runs shows the same gap shrinking by that much - and stays available to whatever shortens the
  app's launch. It is not worth two seconds spent at every launch for a Run nobody measured.
- The read is not where the rest of the boot goes. What stands between 3.42 s and a third of the
  baseline is the imports' *execution* on the answer path, and the largest single item is
  `jupyter_ai_persona_manager`'s 0.676 s. `jupyter_server` has no setting that defers it, so reaching
  it would be a second substitution of the kind [ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md)
  documents, with its own measurement and its own decision.
- **This forbids** naming extension packages in the app to decide what the pre-read warms, and
  warming in the pre-read anything a start does not import.
