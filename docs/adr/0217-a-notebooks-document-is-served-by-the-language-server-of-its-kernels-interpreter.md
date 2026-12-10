# ADR-0217 — A notebook's document is served by the language server of its kernel's interpreter

Status: accepted
Date: 2026-12-09

## Context

`pylsp` runs on the Space's musl `python3` (ADR-0166 keeps the server musl and only the kernel glibc),
while a notebook's kernel is the gnu payload or a project venv. Its jedi therefore resolves imports
against a user base the kernel never sees. Measured on the shipped stack: completion at a package
the kernel's venv holds answers **nothing** until `pylsp.plugins.jedi.environment` names that venv -
then 117 items including the package. The reported document's imports were flagged by pycodestyle's
`E402`, not by an import-resolution rule, so the squiggles and this gap are two defects.

`StdioLanguageServer` was one process per Space (ADR-0199). One jedi environment is configured per
server, and two notebooks on different kernels must both be right, so a Space is not the unit.

## Decision

1. A document's sync names its notebook's kernel. `LanguageServerPort.openDocument`/`changeDocument`
   take a `kernel: String?`; asks find their server through the uri's last sync.
2. `StdioLanguageServer` runs **one server per (Space, kernel)**, keyed by the Space id and the
   kernelspec name. A kernel change closes the document on the old server before the new one opens
   it, so two servers never publish for one uri. `stop(space)` ends every server of that Space.
3. The launch carries its settings: `spawn` returns `PylspStart(process, settings)` and the adapter
   sends them as `workspace/didChangeConfiguration` after the handshake. `startPylsp` reads them with
   `pylspSettings`, beside the `kernel.json` the process is started from.
4. `pylspSettings` sends `pylsp.plugins.jedi.environment` = the spec's `argv[0]`, and
   `pylsp.plugins.jedi.env_vars` = the Space's environment with the spec's own `env` layered over -
   which is where the glibc half lives (`LD_PRELOAD`, `PROOT_SIGSYS_ENOSYS`,
   `PYTHONUSERBASE=/pkgs-gnu`), so jedi's probe subprocess starts the way the kernel does.
5. `KernelSpec` carries its `interpreter` (`argv[0]`), read by `kernelSpecOf` for both the disk and
   the live catalogue. The editor passes `session.opened?.kernelName` - a sync only runs while a
   kernel session exists, so the interpreter is always known before a document is sent.

## Options considered

| Option | Pro | Con |
|---|---|---|
| One server per (Space, kernel) (chosen) | Each notebook resolves against its own interpreter; a server's settings never change under it | A second kernel in one Space costs a second process (~50 MB) |
| One server per Space, reconfigured per document | One process | Two notebooks race one workspace-wide setting; jedi caches environments per path |
| One server per notebook | Matches vscode-jupyter's controller | Memory per notebook, and two notebooks on one kernel would pay twice |
| Extra `jedi.extra_paths` computed by the app | No interpreter subprocess | Re-implements `sys.path` (`.pth`, `--system-site-packages`) and misses what jedi's own probe knows |

The reference settles the unit: `vscode-jupyter@f01d80ca src/standalone/intellisense/notebookPythonPathService.node.ts`
gives the language client the kernel's python path **per notebook URI**; jupyterlab-lsp leaves
`jedi.environment` a global setting, which is the shape this decision declines.

## Consequences

- A venv-kernel notebook's completion, hover and definition answer from that venv, including a
  package a `%pip` installed after the server started (the venv's site-packages is already on the
  probe's `sys.path`, so a new module there is found).
- A Space with two kernels runs two `pylsp` processes; the last notebook's close and the Space's Stop
  end both (ADR-0199's lifetime rule, applied per server).
- `capabilities(space)` still starts a kernel-less server: no production caller uses it, and the
  contract test is its only reader.
- The per-kernel environment is not persisted: the notebook's `kernelspec` already names it, and a
  relaunch resolves the same interpreter.
- Reproduced and closed on the tablet: on a venv-kernel notebook, `tb.` offered nothing before the
  change and lists `SEPARATING_LINE` after it, with the package's version printed by the cell.
