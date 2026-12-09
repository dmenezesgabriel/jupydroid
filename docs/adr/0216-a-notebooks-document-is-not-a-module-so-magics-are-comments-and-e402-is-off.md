# ADR-0216 — A notebook's document is not a module: magics are sent as comments and E402 is not a notebook rule

Status: accepted
Date: 2026-12-09

## Context

The language server is handed one synthetic Python file made of every code cell joined with two
blank lines (`NotebookVirtualDocument`, `packages/lsp/src/virtual/document.ts`). Two of the marks it
pushes on that file are not about the person's code:

- A **line magic or shell escape** (`%pip install …`, `!pip …`) is not Python. pyflakes answers
  `invalid syntax` on it and pycodestyle `E225 missing whitespace around operator` - both reported
  on a line IPython runs successfully.
- **`E402 module level import not at top of file`** lands on every import in a cell that follows a
  statement in an earlier cell, because the joined document has one "top of file". In a notebook
  that is the normal shape, not a style error.

Measured against the shipped stack (`pylsp 1.15.0`, `pyflakes 3.2.0`, `pycodestyle 2.12.1`), on the
reported document:

```
sev=1 pyflakes    invalid syntax
sev=2 pycodestyle E225 missing whitespace around operator
sev=2 pycodestyle E402 module level import not at top of file   (x4, one per import)
```

`F401 imported but unused` is a real finding on the joined module and stays.

## Decision

1. `NotebookVirtualDocument` sends each IPython line magic or shell escape as a **comment**: the
   line's first non-space `%` or `!` becomes `# ` (the second character a space), so the line is a
   comment pycodestyle accepts instead of trading one false mark for `E265`. Characters, lines and
   columns do not move, so every cell/line/offset the document maps still names the same text; the
   server simply parses a comment.
2. A formatting or rename reply is in those masked coordinates. A cell that held a magic gets its
   own lines back from the original source; a reply that changed a magic cell's line count is
   refused rather than mapped by guess.
3. A Space's `pylsp` is told `pylsp.plugins.pycodestyle.ignore = ["E402"]` through
   `workspace/didChangeConfiguration` - the server's own documented channel.

The rule is IPython's own `TransformerManager`: a leading `%`/`!` is a magic independently of string
state, so a `%pip` inside a triple-quoted string is masked too, exactly as IPython would have run it.
A cell magic's body is left alone (its language is the magic's), and `obj?` help syntax is out of
scope - no report carries either.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Mask magic lines as `# ` comments (chosen) | Server parses valid Python; nothing is flagged; positions unchanged | Masked lines must be restored from formatting/rename replies |
| Filter diagnostics whose line is a magic | No text transform | The server still fails to parse the document, so completion/definition suffer |
| Keep the `!pip` diagnostic with a `%pip` quick fix (vscode-jupyter) | Teaches the right form | It exists there because that client cannot hide its server's error; we can |
| Ignore E402 globally (chosen) | One server key, no rule re-implemented | A real `.py` document would lose it - `JD-139` must revisit |
| Filter E402 per cell (ruff's notebook rule) | Keeps E402 after code *inside* one cell | Re-implements pycodestyle's statement walk in the app |

## Consequences

- The reported `%pip` line and the four imports draw nothing. The unused import keeps its `F401`.
- A notebook whose cell holds a magic is formatted as a whole only when the formatter's reply keeps
  its line count; otherwise the cell is left alone, which is the existing refusal shape.
- `JD-139`, the file editor's pylsp, inherits the settings channel and must decide whether `E402`
  matters for a real file: the ignore lives per server, not per document.
- The reference does not do this: `jupyterlab@7f0e6906`'s virtual document model has an extractor
  for foreign-language cells but no magic transform, and vscode-jupyter only diagnoses `!pip`.
- Reproduced and closed on the tablet: the reported notebook's magic line read `invalid syntax` and
  `E225`, its imports `E402`; after the fix the same document carries only the unused-import warning,
  and completion at `tb.` answers `SEPARATING_LINE` from the kernel's venv.
