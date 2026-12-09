# JD-156 — A notebook's language server speaks for its kernel, and not against its magics

Milestone: `M13.5` · State: open · Depends on: JD-055, JD-119 · Closes: GAP-250

## Outcome

On a notebook whose kernel is a project venv, an import that a `%pip` installed into that venv
resolves to it — completion, hover and definition answer from the venv's packages — and an IPython
magic line such as `%pip …` or `!pip …` is not reported as a Python error. The false `E402` marks a
concatenated notebook draws on later cells' imports are gone too.

## What the report actually shows

Measured against the shipped stack (`python-lsp-server==1.15.0`, `pyflakes==3.2.0`,
`pycodestyle==2.12.1`, the versions `tools/rootfs/requirements.lock` pins), on the report's cells:

| Mark | Message | Source |
|---|---|---|
| red under `pip` | `invalid syntax` (severity 1) | `pyflakes` — the `%` of a line magic |
| yellow over its tail | `E225 missing whitespace around operator` (severity 2) | `pycodestyle` |
| yellow, each of the four import lines | `E402 module level import not at top of file` (severity 2) | `pycodestyle` |

`E402` survives with the magic line removed: a notebook's cells are concatenated into one module,
so a statement in an earlier cell is already an "import boundary". It is a notebook-shaped false
positive, not a missing-package report. pyflakes' `F401 imported but unused` is a *correct* warning
and stays.

The genuine resolution gap is invisible in the squiggles: with `pylsp.plugins.jedi.environment`
pointed at a venv interpreter, completion at `tabulate.` answers 117 items including that package;
with it unset, 0. The demo therefore proves resolution through completion/hover, not through the
absence of a warning.

## Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The first ask still spawns lazily; a second kernel's first ask spawns its own server and does not disturb the first's documents. |
| Empty (with actionable CTA) | A notebook with no live kernel asks nothing, as today (`session.opened` gate). |
| Error (cause + recovery / retry) | A spec with no readable `argv[0]` falls back to no jedi environment rather than failing the ask; a failed handshake still leaves no process (existing rule). |
| Success | `%pip`/`!pip` lines carry no mark; a later cell's imports carry no `E402`; completion in a venv-kernel notebook lists the venv's members. |
| Persisted after kill & relaunch | Nothing new is persisted: the kernel spec is already the notebook's metadata; a relaunch resolves the same interpreter. |
| Layouts & accessibility | No new surface: marks and the completion popup are the existing ones; TalkBack reads the same `diagnosticSummary`. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `JD-139` (the file editor's pylsp) reuses the settings and must decide whether `E402` applies to a real `.py` file. |

## Demo

Run by the agent, not a human, on `SM-X216B`:

1. Fresh install of this tree's debug APK over the tablet's app.
2. In the base Space's terminal, `jupydroid-env create hello`, then seed
   `hello/lsp-magics.ipynb` with kernelspec `hello-.venv` and three cells:
   `import sys` / `sys.executable`, `%pip install -q tabulate`, and
   `import tabulate as tb` / `print(tb.__version__)` / `tb.` .
3. Open it, run cell 1 (starts the venv kernel), run cell 2, run cell 3; screenshot and dump at
   each step. Before the fix the dump carries `invalid syntax` and `E402 …` marks; after it, none.
4. Tap into cell 3 after `tb.` and take the frame: the completion popup lists `tabulate` members
   from the venv.
5. Run a cell that imports a name it never uses: its `F401 imported but unused` warning still
   shows — the fix removed false positives, not pyflakes.
6. Kill and relaunch; reopen the notebook and repeat step 4 — the venv's members are still there.

Evidence is local and never committed (ADR-0132), with a dump beside every screenshot.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | PARTIAL | `packages/lsp/src/virtual/document.ts`, `packages/lsp/src/extractors/types.ts` | One virtual document per notebook language; the extractor model exists so magics can be excluded from what a server parses. No kernel interpreter is wired to `jedi.environment`. |
| `vscode` | ABSENT | `src/vs/workbench/contrib/notebook` | Core owns notebook cells and their documents; it has no concept of the kernel's Python environment (that is the extension's). |
| `vscode-jupyter` | FULL | `src/standalone/intellisense/notebookPythonPathService.node.ts`, `src/standalone/intellisense/diagnosticsProvider.ts` | Hands the notebook's kernel interpreter to the language client per notebook URI; separately diagnoses `!pip`/`!conda` with a `%pip` quick fix. |
| `intellij-community` | ABSENT | `plugins/lsp`, `plugins/terminal` (checked); no Python plugin in the community tree | The LSP client is a project-level service; no notebook-to-interpreter wiring to copy. |
| `termux-app` | ABSENT | — | A terminal; no notebook or LSP. |
| `winlator` | ABSENT | — | A container launcher; no notebook or LSP. |
| the shipped rootfs | FULL | `usr/bin/pylsp`, the plugins `requirements.lock` installs | pylsp 1.15 with pyflakes+pycodestyle on (pylint, flake8, pydocstyle off by default) is exactly what produced the report. |

**Count:** 3 of 7 implement anything here (1 FULL, 1 PARTIAL, 1 ABSENT-but-close). The decision
this item makes is which reference's shape to take: vscode-jupyter's per-notebook interpreter, with
the magic exclusion jupyterlab's extractor model describes and neither reference implements in the
text it sends.

## Implementation inventory

### vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155

| Concern | Files |
|---|---|
| Kernel interpreter per notebook | `src/standalone/intellisense/notebookPythonPathService.node.ts` |
| Magic diagnostics | `src/standalone/intellisense/diagnosticsProvider.ts` |
| Kernel path the client sees | `src/kernels/helpers.node.ts` (`_VSCODE_sys.executable` probe) |

### jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12

| Concern | Files |
|---|---|
| Virtual document | `packages/lsp/src/virtual/document.ts` (`blankLinesBetweenCells`, `cell magics`/`line magics` notes) |
| Foreign-code / magic extraction model | `packages/lsp/src/extractors/types.ts`, `packages/lsp/src/extractors/text_extractor.ts` |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Magic lines | jupyterlab → extractor model that excludes them; vscode-jupyter → a diagnostic on `!pip` | Excluding needs a transform with position preservation; diagnosing keeps a false error | Mask: each `%`/`!` line's first non-space character becomes `#` in the text sent, same length, same line count. The server then parses Python, and *nothing* is flagged — which is the capability. |
| `E402` | pylsp → `pycodestyle.ignore`; ruff's notebook mode → "top of **cell**" | The knob disables it for the whole document; the cell rule re-implements pycodestyle in our mapping | `pylsp.plugins.pycodestyle.ignore = ["E402"]`: the document is a notebook, not a module; one server key, no re-implementation. `JD-139` revisits it for real files. |
| Notebook interpreter | vscode-jupyter → per notebook URI; jupyterlab-lsp → a global `jedi.environment` setting | Per-notebook needs a server per interpreter; global is wrong with two kernels | One `pylsp` per (Space, kernel), configured with the kernel's `argv[0]` and the spec's own `env`. A kernel change re-syncs to the new server and closes the old document. |
| Replacement of the text | Mask at send time only, or mask the virtual document | A formatting reply can rewrite a masked line back into the cell | Mask the virtual document and restore magic lines from the original cell when a formatting/rename reply is sliced back; a reply that changes the cell's line count is refused for a cell that holds a magic. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Virtual document | `NotebookVirtualDocument` — concatenates code cells, maps positions both ways | `jupyterlab@7f0e6906 packages/lsp/src/virtual/document.ts` | present and partial: no magic handling; the document is sent verbatim |
| Notebook environment | absent — the app sends `initializationOptions: null` and no settings (`LspWire.initializeParams`) | `vscode-jupyter@f01d80ca src/standalone/intellisense/notebookPythonPathService.node.ts` | absent |
| Server settings channel | absent — `StdioLanguageServer` never sends `workspace/didChangeConfiguration` | pylsp's own `CONFIGURATION.md` | absent |
| Kernel → interpreter | `kernelInterpreterOf(spec)` reads `argv[0]` for environment registration (`data/disk/SpaceKernelDirs.kt`); `KernelSpec` drops it | — | present but unreachable from the editor |
| Magic diagnostics | pylsp flags them as errors (measured) | `vscode-jupyter@f01d80ca src/standalone/intellisense/diagnosticsProvider.ts` | absent (and worse than the reference: an error, not a suggestion) |
| `E402` on later cells | pylsp flags every import after the first statement (measured) | ruff (external) → top-of-cell | absent |

## Deviations

- We do not add a `!pip` diagnostic with a quick fix, as vscode-jupyter does: the reference's
  diagnostic exists because VS Code cannot hide the error its Python server raises; we can, so the
  magic is silent.
- The mask is line-based and mirrors IPython's own line transformer, including its quirk of treating
  a `%` at a line start inside a triple-quoted string as a magic. Documented in a code comment.

## Open decisions

Settled by the measurements above; recorded in ADR-0216 (the document is not a module: magics are
masked and `E402` is not a notebook rule) and ADR-0217 (a notebook's document is served by the
server of its kernel's interpreter).

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `Space.kt` (`KernelSpec.interpreter`) |
| `domain/port` | `LanguageServerPort.kt` (document sync names its kernel) |
| `data/<mechanism>` | `KernelSpecJson.kt`, `PylspSettings.kt` (new), `StdioLanguageServer.kt`, `AndroidBaseSpace.kt` |
| `data/fake` | `FakeLanguageServerPort.kt`, `FakeKernelSpecs`/fixtures |
| `ui/<screen>` | `NotebookVirtualDocument.kt`, `NotebookLanguageDocument.kt`, `NotebookKernel.kt` |
| `di/AppContainer` | unchanged signature, new settings closure at `baseSpaceLanguageServerPort` |
| unit tests | `NotebookVirtualDocumentTest`, `NotebookLanguageDocumentTest`, `StdioLanguageServerTest`, `KernelSpecJsonTest`, `PylspSettingsTest` |
| instrumented tests | `LanguageServerDeviceTest` (settings round trip), a venv-completion probe |
| `.maestro/` flow + `scripts/` driver | `lsp-notebook-kernel.yaml` + `scripts/notebook-language-server-driver.sh` |

## Tasks

- [ ] T1 — PRD written; the report reproduced on `SM-X216B` with the marks' messages, screenshots and
  dumps, and the completion gap, captured locally (ADR-0132). Commit: `docs(prd)`.
- [ ] T2 — Magic lines are sent as comments: red on `NotebookVirtualDocumentTest`, green transform,
  magic lines restored on formatting/rename replies; device probe against real pylsp. Commit:
  `fix(editor)`.
- [ ] T3 — The document is served with its notebook's settings: `E402` off, and the server chosen by
  the kernel's interpreter with `jedi.environment`/`jedi.env_vars` read off the spec. Red on
  `StdioLanguageServerTest`, `PylspSettingsTest`, `KernelSpecJsonTest`, `NotebookLanguageDocumentTest`;
  green model, port, adapter, settings, per-kernel pool, plumb; device tests for `E402` and for
  completion from the kernel's user base. Commit: `fix(editor)`.
- [ ] T4 — Agent-run demo (flows + driver), ADRs, backlog row corrected, PRD deleted. Commits:
  `test(editor)` for the flows and driver, `docs(backlog)` with `Order-Done: 44`.

## Out of scope

- The file editor's pylsp (`JD-139`) — it takes this settings channel and decides `E402` for a file.
- Other IPython-only syntax (`obj?`, `%%bash` bodies) — recorded in the code comment; no report.
- The `%pip` install UX (`JD-141`, `JD-142`) and wheel selection (`JD-158`).
