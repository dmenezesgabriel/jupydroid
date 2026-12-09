# JD-154 — A stop leaves no kernel behind

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: `GAP-248`

## Outcome

After the user stops a kernel — the Space's Stop, the Running panel's kernel stop, or the notebook's
kernel stop — nothing it should have ended is left listed by `api/kernels`, running in `ps`, or
answering on its channels.

### Completeness & UX states (required for user-facing `JD-NNN` items)

This item changes no screen. Its states are the server's.

| Dimension | Expected behavior |
|---|---|
| Loading | A stop in flight keeps the rows it had; nothing is removed before the server has ended the kernel. |
| Empty (with actionable CTA) | A server with no session holds no kernel once its spare has been settled: `GET api/kernels` is `[]`. |
| Error (cause + recovery / retry) | A refused `DELETE api/kernels/<id>` is logged with the status it got; the spare never makes a session fail, and a later Space start replaces it. |
| Success | Each of the three stops leaves no session, no kernel in `GET api/kernels`, and no `ipykernel` alive. |
| Persisted after kill & relaunch | Nothing persists: a stopped Space's server and kernels are gone; a start begins a fresh generation. |
| Layouts & accessibility | `—` (no screen changes). |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

On **`SM-X216B`** (only arm64 ships a rootfs; on x86_64 the app answers with `FakeKernelGateway`).
Every screen-changing step gets a screenshot and a UI dump; the readings are `GET api/kernels` (over
`adb forward` and the runtime file's token) and `ps -A -o PID,CMDLINE | grep -- '-m jupydroid_kernel'`.

1. Fresh install; enter `base`; seed and open a notebook **inside a folder** so the session cannot
   bind the pre-started default kernel, and run a cell that prints a computed value.
2. Read `api/kernels` and `ps`. **Red before the fix:** the session's kernel *and* the unclaimed
   spare are listed, and the spare reports `execution_state: "starting"`.
3. Notebook `⋮` → **Shut Down Kernel**. Read again. **Red before the fix:** the spare is still listed
   and still in `ps`; it answers `GET api/kernels/<spareId>`. After the fix both are empty.
4. Run a cell again; open **Sessions and Tabs** → the session row's **Shut Down Kernel**. Read again.
5. Run the long cell, tap the notebook's Stop square (**Interrupt kernel**), read again: the kernel is
   still listed and answers, which is what an interrupt means; the cell reads `KeyboardInterrupt`.
   Then the `⋮` menu stop leaves none.
6. Go home and press **Stop Base**. The server and its kernels are gone from `ps`; Run again and the
   fresh server answers `GET api/kernels` with `[]` until a notebook opens.

The item is not `shipped` until this has been run on the tablet, with the artefacts kept local and
never committed ([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | PARTIAL | `packages/services/src/session/restapi.ts`, `packages/services/src/kernel/restapi.ts`, `packages/apputils/src/sessioncontext.tsx` | Every kernel belongs to a session or is deleted by id; `DELETE api/sessions/<id>` ends the session and its kernel, and a dispose shuts the kernel only when `shutdownOnDispose` says so. No pre-started kernel exists, so no stop can strand one. |
| `vscode` | ABSENT | — | The workbench has no kernel model. |
| `vscode-jupyter` | PARTIAL | `src/kernels/jupyter/launcher/serverPreload.node.ts`, `src/kernels/jupyter/session/jupyterKernelSessionFactory.node.ts` | Preloads a **server**, never a kernel; the kernel starts on demand from `startNew` and belongs to a `IKernel` the extension disposes. |
| `intellij-community` | ABSENT | `jupyter/src/…` (9 files: language/file-type plumbing only) | Community has no kernel lifecycle to compare. |
| `termux-app` | ABSENT | — | A terminal app; no kernels. |
| `winlator` | ABSENT | — | A container runner; no kernels. |
| the shipped rootfs | FULL | `usr/lib/python3.12/site-packages/jupyter_server/services/kernels/handlers.py`, `.../services/sessions/sessionmanager.py`, `.../serverapp.py` | The server is the authority: `DELETE api/kernels/<id>` shuts one kernel, `DELETE api/sessions/<id>` shuts the session's kernel, `POST api/shutdown` shuts all of them. Nothing is pre-started by core `jupyter_server`. |

**Count:** 3 of 7 implement a kernel lifecycle, 0 of 7 pre-start an unowned kernel. The absence is the
point: every reference ties a started kernel to an owner that ends it. Our spare is the only kernel
with no owner, and this item gives it one.

## Implementation inventory

### `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`

| Concern | Files |
|---|---|
| Domain model | `packages/services/src/session/session.ts` (`Session.IModel`, `kernel` nullable) |
| Port / protocol | `packages/services/src/session/restapi.ts` (`shutdown`), `packages/services/src/kernel/restapi.ts` (`shutdownKernel`) |
| Adapter | `packages/services/src/session/manager.ts` (`shutdown`, `shutdownAll`, reconcile on `running`) |
| UI entry point | `packages/running-extension/src/index.tsx` (a session row's shutdown), `packages/notebook-extension/src/index.ts` (`notebook:shutdown-kernel`) |
| Persisted state | none: the server's session list is the truth |
| Empty / error / loading states | `restapi.ts` treats 404 as already gone, 410 as "kernel deleted but session not", 204 as done, anything else as a refusal |
| Accessibility specifics | n/a |
| Edge cases it handles | a kernel culled under a session (`row_to_model` deletes the row); a dispose with `shutdownOnDispose` false leaves the kernel for reattach |

### `vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155`

| Concern | Files |
|---|---|
| Domain model | `src/kernels/types.ts` (`IKernel`, kernel connection metadata) |
| Port / protocol | `src/kernels/jupyter/session/jupyterKernelSessionFactory.node.ts` (`startNew`) |
| Adapter | `src/kernels/jupyter/launcher/serverPreload.node.ts` (server only), `src/kernels/jupyter/session/jupyterSession.server.ts` |
| UI entry point | the notebook's kernel picker and restart/interrupt commands |
| Persisted state | `WORKSPACE_MEMENTO`'s last-notebook date, which decides *server* preload |
| Empty / error / loading states | a kernel start failure surfaces on the notebook's status |
| Accessibility specifics | n/a |
| Edge cases it handles | preload runs only when a local server is configured and a notebook was opened in the last 7 days; it never pre-starts a kernel |

**Where the references disagree:** jupyterlab ends a kernel through its session; vscode-jupyter ends
one through the `IKernel` it owns. Neither leaves a started kernel without an owner. That is the
decision this item takes: **a kernel the app starts has an owner that ends it** — either the session
that binds it, or the app itself when it is no longer useful.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| What a pre-started kernel is for | `vscode-jupyter` → server preload, kernel on demand; `jupyterlab` → no pre-start; `jupyter_server` → nothing pre-started by core | Our spare buys the 0.1 s kernel window ADR-0080 measured; no reference has it | Keep the spare: the gain is measured and the item is not about removing it |
| What a spare nobody binds does | `jupyter_server` → cull after `cull_idle_timeout` (5 min default, never when 0) | Leaves a listed, answering kernel past every stop until the cull, and forever with idle `0` | **Settle it at the first session**: the session that cannot bind it retires it (`DELETE api/kernels/<id>`) |
| Where the settlement lives | the three stops → each asks the server for leftovers | Three copies of one policy, and a fourth stop would forget it | One operation on the spare's owner (`SpaceServer`), called where a session starts — the first moment the spare's usefulness is decided |
| How a retirement runs | cancel the in-flight `POST api/kernels` | Cancelling mid-request orphans the kernel with nobody holding its id | Await the start and then delete the id, on the application scope, so the session never waits |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A session ends its kernel | `app/src/main/java/com/jupydroid/app/data/space/BaseSpaceKernelSessions.kt`, `.../BaseSpaceKernelGateway.kt` | `jupyterlab@7f0e6906 packages/services/src/session/restapi.ts` | complete |
| A kernel can be ended without a session | absent: `KernelLifecycle` has interrupt/restart by id and session shutdown, no `DELETE api/kernels/<id>` | `jupyterlab@7f0e6906 packages/services/src/kernel/restapi.ts` | absent |
| A pre-started kernel has an owner | present but partial: `SpaceServer` owns the deferred, `SpareBindingKernelLifecycle` binds or leaves it | `vscode-jupyter@f01d80ca src/kernels/jupyter/session/jupyterKernelSessionFactory.node.ts` (owner disposes) | present but partial: an unbound spare is left to the server's cull |
| A stop leaves nothing behind | complete for session kernels and the Space's Stop; partial for the unbound spare | `jupyterlab@7f0e6906 packages/running-extension/src/index.tsx` | partial |

## Deviations

- **We keep a pre-started kernel** where no reference does. That is ADR-0080's measured 0.1 s kernel
  window, and this item does not reopen it.
- **Retiring at the first session** is stricter than ADR-0080's "left to the server's cull". The cull
  is a server-wide timer, so it cannot distinguish a spare nobody will use from one a later root
  document could still bind; the first session's choice can. The cost is that a later root document
  pays the kernel window, which ADR-0080 already promised as a first-session-only gain.
- **An interrupt is not a stop.** The notebook's Stop square is `interrupt` (`POST
  api/kernels/<id>/interrupt`) and must leave the kernel listed and answering. The item's "leaves no
  kernel" applies to the three stops, not to interrupt; the demo records the interrupt reading as
  expected.

## Open decisions

1. **Is the unclaimed spare the stale kernel the user reported?** The GAP entry has no capture. The
   premise is measured first, red on the pre-fix build: a session that cannot bind the spare, then a
   notebook stop, leaves one bare kernel listed, in `ps`, and answering. If `GET api/kernels` after
   that stop holds only the stop's own kernel, the premise is false and the next suspect is the stop
   path itself, measured the same way before any code is written.
2. **Does a bare spare's `execution_state` stay `starting`?** The demo reads it on the spare; if it
   reads `idle`, the OpenCode observation came from a notebook's kernel and is not this item's.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `app/src/main/java/com/jupydroid/app/domain/model/KernelSessionRegistry.kt` (unchanged) |
| `domain/port` | no port change: `KernelLifecycle` is the data layer's own contract, not a domain port |
| `data/<mechanism>` | `app/src/main/java/com/jupydroid/app/data/space/KernelLifecycle.kt` (`shutdownBareKernel`), `.../SpaceServer.kt` (one spare settlement), `.../SpareBindingKernelLifecycle.kt` |
| `data/fake` | no new port, so no new fake; `FakeKernelLifecycle` (tests) records the bare-kernel delete |
| `ui/<screen>` | none |
| `di/AppContainer` | none: the composition already hands `SpareBindingKernelLifecycle` the `SpaceServer` |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/SpareBindingKernelLifecycleTest.kt`, `SpaceServerTest.kt`, `FakeKernelLifecycle.kt`, a `KernelLifecycle` status test |
| instrumented tests | none: the question is the wire, and the device driver reads it |
| `.maestro/` flow + `scripts/` driver | `scripts/stop-leaves-no-kernel-driver.sh` with `.maestro/` parts for the three stops |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] T1 — Red measurement on the tablet: the unclaimed spare survives a notebook stop (`api/kernels`
      + `ps` before and after), and the three stop paths are read the same way.
- [x] T2 — `KernelLifecycle.shutdownBareKernel`: 204/404/other statuses, red first.
- [x] T3 — `SpaceServer` settles its spare once: claim or retire, one DELETE, no orphan on cancel.
- [x] T4 — `SpareBindingKernelLifecycle` retires the spare when the first session cannot bind it.
- [x] T5 — The ADR supersedes ADR-0080's cull-only consequence; the backlog row states interrupt is
      not a stop.
- [x] T6 — The driver + demo on `SM-X216B`, red on a pre-fix APK and green on the fix.

## Out of scope

- Removing the spare or changing its 0.1 s gain (ADR-0080's measurement stands).
- The cull timers, the idle backstop, and the Space's `POST api/shutdown` (already ends the tree).
- A general kernel list in the UI: the Running panel lists sessions, and this item does not add a
  kernel surface.
- `GAP-245`–`GAP-250`'s other reports (`JD-155`–`JD-158`).
