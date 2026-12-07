# ADR-0205 — A preserved field is read as data, never validated

Status: accepted
Date: 2026-12-07

## Context

nbformat is an **open** format and says so in its own types: every interface in JupyterLab's
`packages/nbformat/src/index.ts` extends `PartialJSONObject`, meaning "these keys, plus anything
else". This app honours that on the write side by carrying the file's own JSON verbatim
(`PreservedJson`, `app/src/main/java/com/jupydroid/app/domain/model/Notebook.kt`) and writing over it
rather than rebuilding from what it models.

The read side had not followed. Two readers reached into preserved JSON through
`kotlinx.serialization`'s `jsonPrimitive`, which **throws** `IllegalArgumentException` on an object
or an array, and which reads `JsonNull` as the literal string `"null"`:

| Reader | Counterexample | What a person saw |
|---|---|---|
| `Notebook.metadataString` | `"language_info": {"name": {}}` | the throw reached `EditorViewModel`'s catch and became the notebook's whole error, so a hand-edited file or another tool's did not open |
| `Notebook.metadataString` | `"language_info": {"name": null}` | the file opened asking for a kernel whose language was the literal `null` — the picker drew *Start null Kernel* |
| `NotebookOutputReader.toDomainOutput` | a malformed member inside one stored output | fixed first, and its doc comment already states the rule |

The reference answers the same class of failure the same way: JupyterLab reads
`info?.name ?? ''` and never validates the value
(`jupyterlab@7f0e690680 packages/notebook/src/model.ts:235-237`), and its server's `fileio.py` joins
a path rather than resolving it. A document that another tool wrote is common enough to keep, and
the app is not the gatekeeper of a format it does not own.

## Decision drivers

- **A file the app did not write must open.** The user's document is the unit of value; one field
  the app does not model is not a reason to refuse the document.
- **The two failures are one line of code apart.** Both halves came from `jsonPrimitive`, so one
  reading rule closes the class rather than each field's example.
- **A field the app acts on still has to be well-formed.** `kernelspec.name` decides which kernel
  starts, `cell_type` decides how a cell runs, and `source` is the text a person edited. Guessing
  there would run the wrong thing; that failure is the file's error and is reported as one.

## Decision

A field the app **preserves** is read as data: `as? JsonPrimitive` and `contentOrNull`, never
`jsonPrimitive`. A value of the wrong shape reads as *absent* — `metadataString` returns `null`,
which `kernelLanguage` and `KernelPreference` already model — and the file opens. The value is
written back verbatim on the next save, so nothing the app did not understand is destroyed.

A field the app **acts on** is decoded into a type, and a file whose shape cannot satisfy it is the
error it is.

## Consequences

- `Notebook.metadataString` reads `(… as? JsonPrimitive)?.contentOrNull`, and a JSON null is *no
  language* rather than the string `"null"`.
- A malformed preserved field is invisible on screen. That is the intent: it was never a control,
  and the browser, the editor and the kernel picker behave as they do for a file that never had it.
- A future reader of preserved JSON is held to this rule; `jsonPrimitive` on preserved data is the
  defect this ADR exists to stop repeating.
