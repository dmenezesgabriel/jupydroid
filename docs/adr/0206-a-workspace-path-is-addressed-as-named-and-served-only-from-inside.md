# ADR-0206 — A workspace path is addressed as named and served only from inside

Status: accepted
Date: 2026-12-07

## Context

`WorkspaceRoot.fileAt` admitted a path by comparing `File(root, path).canonicalFile` with the
root. Canonicalising resolves the **final** component, and the canonical path of a symlink is its
target — so a link in the workspace that pointed out of it was refused by every operation,
including the two whose only job is to act on the link itself. `GAP-235` recorded the two shapes:

| Counterexample | What a person saw |
|---|---|
| `ln -s ../../../.. escape`, then Delete in the Explorer | `path 'escape' is outside the workspace` — a row that is listed and cannot be removed |
| `ln -s nowhere untitled.py`, then New → New Python file | the app said `untitled.py` was created; `createNewFile` had returned `false` (`O_EXCL` refuses a symlink) and nothing was written |

The second half came from `freeNameIn` asking `File(parent, it).exists()`, which follows the link
and answers "free" for a name that a broken link holds — while `isPresent` sits three methods away
for exactly that question.

The two are one mistake: one question ("where is this path allowed to be?") was asked by callers
that meant two different things. A delete names an entry; a read serves what is behind it.

Both references address a link as a link. jupyter_server joins and `normpath`s without resolving
and stats with `os.lstat` (`usr/lib/python3.12/site-packages/jupyter_server/services/contents/fileio.py:290-329`);
Winlator checks `isSymlink` before it walks or deletes (`app/app/src/main/java/com/winlator/core/FileUtils.java:110-119`).
Neither resolves the final component, and neither refuses a link because of where it points.

Measured on the JVM this app runs (`java.io.File.getCanonicalFile`, OpenJDK on Android): a **dangling**
link canonicalises to the link's own path, while a link whose target exists canonicalises to the
target. So the guard is only about a link that actually resolved somewhere, and a parent chain is
the part that can be resolved safely.

## Decision drivers

- **An entry the browser lists must be removable.** The workspace is shared with the kernel; a cell
  can make a link, the Explorer shows it, and a row nothing can delete is a defect on its own.
- **Addressing an entry is not serving it.** The contract is explicit — "a path outside the
  workspace is refused rather than served … and it must not depend on the UI never asking"
  (`app/src/test/java/com/jupydroid/app/domain/port/WorkspaceRepositoryContract.kt`). Making the
  link addressable must not open the app's private files to the browser.
- **One rule in one place.** The containment decision already lives in `WorkspaceRoot`; a second
  copy in each adapter is how the read side and the write side drift apart.

## Decision

`WorkspaceRoot` answers two questions, and a caller picks by what it is doing:

- **`fileAt(path)` — what does this path name?** The parent chain is canonicalised and must be
  inside the root; the final component is kept as named. A resolved path that leaves the root is
  admitted only when the named entry **is itself a symlink** (`lstat`) whose directory is inside —
  which is exactly the entry a delete or a rename acts on. `..` in the final position is refused
  even though its parent is the root, because it is a traversal and not a name.
- **`servedAt(path)` — may I read or write what is behind it?** `fileAt` plus the fully resolved
  path inside. Every listing, read, save, checkpoint restore, watch and FileProvider share asks
  this, and the search declines a path it refuses rather than ending the walk.
- **`freeNameIn`** serves its directory through `servedAt`, and asks `isPresent` (lstat) for each
  candidate, so a dangling link holds the name it sits on.

`freeNameIn`'s series is unchanged: the server's `untitled`, `untitled1`, `Untitled Folder`,
`Untitled Folder 1`.

## Consequences

- A link that leaves the workspace is listed, renamed and deleted like any other entry. Reading,
  listing or writing *through* it is refused exactly as it was before this ADR, so no route out of
  the workspace is newly open.
- A read through a link whose target stays **inside** the workspace still follows it — unchanged
  behaviour, and the server's. The item addresses the link; what is behind an in-workspace link is
  still the workspace.
- A dangling link holds its name. A creation beside it takes the next name in the series and
  creates a real file, where before it reported a file it never made.
- A search entry the root refuses is declined like a binary file or an unreadable notebook, so one
  link cannot end a walk over the rest of the tree.
- `servedAt` is the name a new adapter must use for anything that reads or writes; `fileAt` is for
  naming an entry. The distinction is the class's, not each call site's, and both doc comments cite
  this ADR.
