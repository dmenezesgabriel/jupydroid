# ADR-0214 — A spare kernel is settled by the first session that starts

Status: accepted
Date: 2026-12-09

## Context

A Space pre-starts one kernel of its default spec when its server starts, so the first notebook
finds a warm interpreter ([ADR-0080](0080-a-space-pre-starts-its-default-kernel-when-its-server-starts.md)).
The first session binds it only when it asks for the default spec, or the spare's own, **and** its
document sits at the workspace root - a bound kernel keeps the spare's cwd
(`jupyter_server 2.21.1 services/sessions/sessionmanager.py`, `create_session`).

ADR-0080 left every other outcome to the server's cull. That is a server-wide timer, and it cannot
tell a spare nobody will bind from one a later root document still could. On `SM-X216B`, with a
notebook in a folder, `GET api/kernels` held the session's kernel *and* the spare, the spare at
`execution_state: "starting"` with no connection. After the notebook's own **Shut Down Kernel** the
server held 0 sessions and the spare was still listed, answered `GET api/kernels/<id>` with 200, and
its `ipykernel` was alive in `ps`. The Space's Stop and the Running panel's stop were measured the
same way: each ends the kernel it addresses, but neither reaches a spare no session bound. With the
Space's idle shutdown set to `0` the cull is disabled, and the spare survives the Space itself.

A kernel the app started with no owner is therefore a kernel the user can see and nothing can stop.

## Decision drivers

- A stop must leave no kernel behind, whatever the notebook's kernel choice or path.
- No stray kernel on `GET api/kernels`, and none answering on its channels.
- The spare's measured gain stays: 0.1 s from the socket opening to the kernel answering, against
  4.3 s with no spare, because its import runs while the user walks to the first cell.
- One place decides the spare's fate; a fourth stop must not have to remember it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave the unbound spare to the cull (ADR-0080 as written) | No new rule; a later root document may still bind it | It is listed and answering for the idle setting (5 min by default, forever when `0`), survives every stop, and reads as stale |
| Give the three stops a "delete any kernel no session owns" pass | No change to the spare's window | Three copies of one policy, a fourth stop can forget it, and the kernel is still there between stops |
| Show bare kernels in the Running panel so the user can end one | The user can always stop it | It makes an implementation detail a row on screen, and the stop the user pressed still leaves it |
| **Settle the spare when the first session starts: bind it, or end it** | One owner, one decision, no stray kernel; the spare cannot be seen after a session exists | A later root/default notebook pays the kernel window when the first session did not bind it |

## Decision

The first session of a server settles the spare: it binds it when the session's kernel choice and
document path suit it, and otherwise ends it with `DELETE api/kernels/<id>` once its own kernel is
up. `SpaceServer.retireSpare` is one atomic take of the same reference `claimSpareKernel` competes
for, so exactly one of them decides; the deletion runs on the application scope and waits out a
spare still starting rather than cancelling it, because a cancelled `POST api/kernels` can leave a
kernel whose id nobody holds.

## Consequences

- `GET api/kernels` holds one kernel per session and no other kernel once a session exists. The
  Space's Stop still ends everything through `POST api/shutdown` -> `kernel_manager.shutdown_all()`.
- The spare is still there before the first session, which is the window it exists for.
- A later root document after a first folder or venv session starts its kernel by name and pays the
  window ADR-0080 measured. ADR-0080 already promised the gain to *the first session* only, so this
  narrows nothing it claimed.
- A retirement the server refuses is logged (`kernel.spare.retirefailed`) and the spare stays until
  the server stops. It is not retried: a spare is an optimisation, and a DELETE loop against a
  server that has already refused would be a second failure for no gain.
- A future reader will be tempted to keep the spare "for the next root document". Do not: that is
  the state that left a kernel with no stop path. The cull is not a substitute - it is disabled by
  the idle setting `0`, and it leaves the kernel visible past every stop until it fires.
