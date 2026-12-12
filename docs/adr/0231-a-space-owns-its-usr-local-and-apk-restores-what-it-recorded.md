# ADR-0231 — A Space owns its `/usr/local`, and apk restores what its own record says the user added

Status: accepted
Date: 2026-12-11

## Context

A build that bumps `BaseSpaceInstaller.BUNDLED_ROOTFS_VERSION` deletes base's top-level entries
except `home/`, `pkgs/`, `.jupydroid/` and `config.json`, then extracts the APK's image
(`app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt`, `replaceImage`). That is
[ADR-0125](0125-a-rootfs-upgrade-replaces-bases-image-and-keeps-its-state.md)'s rule, and it exists so
that no file only the old image carried survives the upgrade: the tablet once held
`tornado-6.5.7.dist-info` beside `tornado-6.6.dist-info`, and a cell imported the version the bump
existed to remove.

The rule's stated cost is that a program the user installed into the rootfs is installed again. Two
of the app's own features make that cost user-visible: the Chat's harnesses are installed by the
user, from Space Settings, into the Space (`app/src/main/assets/install-scripts/opencode.sh`,
`app/src/main/assets/install-scripts/claude-agent-acp.sh`). `opencode.sh` installs
`/usr/local/bin/opencode`. `claude-agent-acp.sh` runs `apk add nodejs npm` and then
`npm install -g @agentclientprotocol/claude-agent-acp`; npm's global prefix on POSIX is `/usr/local`,
so the adapter lands in `/usr/local/lib/node_modules` with its link in `/usr/local/bin`, while the
node runtime it needs lands in `/usr/bin` and `/usr/lib`. A bump therefore leaves half of a working
Chat behind: the adapter file survives nothing, and even if it did, its interpreter would be gone.

Two measurements settle what the image actually owns. Read from the shipped blob:

```sh
T=app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst
tar --zstd -tf "$T" | grep '^usr/local'   # usr/local/, usr/local/bin/, usr/local/lib/, usr/local/share/ - four empty directories
tar --zstd -xOf "$T" etc/apk/world        # the 15 packages this image names explicitly
tar --zstd -xOf "$T" lib/apk/db/installed | grep -c '^P:'   # 52 packages installed, dependencies included
```

The image carries no file under `usr/local` - not one, at any version we have shipped. `/usr/local`
is the FHS's local hierarchy, the place a package manager does not write, and the place our surgery
already treats as user territory: `BaseSpaceInstaller.sweepStaleScriptLinks` deletes only links there,
never a regular file, and says so.

Winlator, whose `.rfs_version` stamp the installer's own comment cites, does not only clear its rootfs
down to `home`: `clearRootDir` keeps `opt` too, and inside it `clearOptDir` deletes every entry but
`installed-wine`, the Wine build the user installed there
(`winlator@fb66541 app/app/src/main/java/com/winlator/xenvironment/RootFSInstaller.java`, `86-111`).
A directory kept across a re-extract for what the user installed is the reference's own shape.

`etc/apk/world` is apk's own record of what was asked for. A user's `apk add` adds a name to it; the
image's packages are the image's own world. The delta between the two is exactly what the user asked
for and the image does not ship.

## Decision drivers

- An update must not silently remove a working Chat.
- What the new image carries must reach an install untouched - ADR-0125's guarantee survives.
- The record of "what the user installed" must exist on an install that predates this change, so the
  first update after it already keeps what is there.
- One mechanism per installer, in that installer's own record, rather than a list we maintain.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Delete every top-level entry but the Space's state (today) | What runs is exactly the shipped image; no stale file can survive | `opencode`, the Chat's adapter and every `npm -g` package die; `claude-agent-acp` loses its runtime |
| **Keep `usr/local` as the Space's, and re-add the packages `etc/apk/world` records beyond the new image's world** | Works on every install that exists today; covers npm globals (npm's prefix), hand-built software and apk packages; offline update still keeps `/usr/local` | A user's `apk add` needs the network to come back; a config file they edited under `/etc` is not carried |
| Keep nothing, and re-run the two harness install scripts after the swap | No new state rule | The 195 MB opencode download and the npm install repeat on every bump; Chat is broken until it finishes; the record of what the user had must be written before the delete, which nothing does today |
| Ship a per-file manifest of the image and delete only the old manifest's entries | Keeps every installer's files, apk's database included | The manifest describes the image being *installed*; an install that predates it carries no list, so the first update still has to delete everything - the update this decision exists for |
| Never replace the image; reach existing installs through idempotent steps (omalauncher's `linux/Bootstrap.kt`, `upgrade/StepJournal.kt`) | No swap, so nothing is lost by definition | An image is not a package repository: every bump would need its own delta steps, and a step that misses one old file reintroduces ADR-0125's duplicate-dist-info defect |

## Decision

**`usr/local` joins the Space's own state and survives an image replacement, and the packages the
user added through apk are re-added from `etc/apk/world` after the swap.**

`BaseSpaceInstaller.replaceImage` keeps `usr`'s `local` child while deleting every other child of `usr`,
and every other top-level entry outside the Space's state, so a replacement never deletes `usr/local`.
`usr/local` is the one directory the shipped image provably never writes, so keeping it cannot leave a
stale image file behind - and that stays true by gate, not by promise: `scripts/check_rootfs_payload.py`
refuses a shipped blob carrying any file or link under `usr/local/`, the empty directories aside.

Everything else keeps ADR-0125's behaviour: `usr/`, `lib/`, `etc/`, `opt/` and the rest are deleted
and extracted again, so `tornado-6.5.7.dist-info` still goes.

Before the delete, the installer copies `etc/apk/world` into the Space's own state. After the extract
it writes the delta - the names in the old world the new image's world does not carry - as a pending
record under `.jupydroid/`. The first start reads that record and runs `apk add --no-cache` for those
names through the Space's own bounded shell (`boundedShellOutcome`, the bounded run the start already
gives a pip install), then marks a name done. It is **launched on the application scope, never
awaited on the server's path**: an offline start must still bring the Space up, and a network that
takes minutes to fail must not hold the server for the length of the bound. The adds are **one
command per name**, because `apk add a b c` resolves the whole request first - a single name the
repositories no longer carry would install none of them and hold every name pending forever, where a
per-name add makes each success durable and leaves only the impossible name pending. A failed restore
stays pending and is retried on the next start rather than reported as success; the Harnesses and
Shells rows read the executable's own presence, so a Space whose packages are not back says so
instead of claiming an install.

The names are re-added without the pins the user may have typed: the new image's repositories hold
their own versions, and a pin the repository no longer carries would be a failure the next start
reports rather than a file we leave lying next to a newer one.

**A row reads the executable, and a file that cannot run counts as absent.** The probe answers
`command -v` and then runs `<executable> --version`; when that run never reached the file - the
shell's own statuses for a failed `execve`, 126 for found-but-not-executable and 127 for not found,
which is what a script whose `#!` interpreter is gone reports - the row reads *Not installed* and
offers Install, whatever the entry otherwise requires. That is the one shape a bump leaves of
`claude-agent-acp`: the adapter is in the Space's `usr/local` and survives, its interpreter `node`
is the image's and does not, so `command -v` answers and `--version` exits 127. Measured through the
real shell by `CatalogProbeDeviceTest` (`app/src/androidTest/java/com/jupydroid/app/data/space/
CatalogProbeDeviceTest.kt`), with two fixtures and the image's own `sh` as the other side of the
rule: a run that happened and printed nothing is still *Installed*. A `--version` that ran and
complained keeps its old verdict, so a shell whose `--version` prints a version and exits 1 is not
called missing.

**The record is what a stopped Space's Settings can honestly say about the restore.** Settings opens
only on a stopped Space, and the shell it prepares passes no restore scope, so a live progress line
for a restore in flight is not a state a person can ever see. What they can see is what the update
still owes: the Harnesses and Shells sections draw one line, from the Space's own
`.jupydroid/apk-restore-pending`, naming the packages a start has not re-added yet - nothing at all
once it is empty, and the port's own words when the record cannot be read. It is a label in the
section's small text, not a control.

pip needs nothing new: every route the Space teaches installs into a base that survives the swap -
bare `pip install` into `pkgs/` (`PYTHONUSERBASE`), `jupydroid-env pip` into `/pkgs-gnu`
([ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)),
`%pip` into the kernel's user base, a project's `venv` under the home. A package installed into the
image's own `usr/lib/python3.12/site-packages` is not one of those routes; it takes an explicit
`pip install --break-system-packages` against the system interpreter, and it is out of scope here.

## Consequences

- `opencode` and every `npm -g` package survive a bump, and `claude-agent-acp` works again as soon as
  its node runtime is restored - typically the first start after the update, with no action from the
  user beyond having a network.
- An offline update keeps `/usr/local` immediately and re-adds the apk packages when the network
  returns. Until then a Chat that needs a restored runtime shows its absence in the Harnesses row; it
  is not reported as installed. The try runs beside the server rather than before it, so an update on
  a network that hangs costs the Space no start time.
- A harness whose files survived but whose interpreter did not reads as absent rather than as
  installed, and the sections name the packages the update still owes - so the recovery (Install, or
  simply the next start once the network is back) is visible where the harnesses are listed.
- A user's `apk add`ed package is restored at the new image's repository version. A file they edited
  under `/etc` is not carried: it is the image's, and the image's version is what the update is for.
- A program built against the old image's libc stays in `usr/local`. Across an Alpine major bump it
  may stop running; the installer does not attempt to recompile it, and the person installs it again.
  `apk`'s own packages do not have this problem because apk reinstalls them.
- A bump still costs a re-extract of the whole image and the storage it needs; that is unchanged.
- The gate is what keeps `/usr/local` safe to keep: an image that starts shipping there fails the
  build, rather than quietly shadowing a user's file after the next update.
