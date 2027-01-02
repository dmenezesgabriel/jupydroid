# ADR-0247 — A Space's Colab CLI keyring is served by the app over Android Keystore

Status: accepted
Date: 2026-12-31

## Context

The official Colab CLI (`googlecolab/google-colab-cli@8ba63ff`, published as
`google-colab-cli==0.8.1`) keeps its OAuth token only in an OS keyring through Python's
`keyring` package (`src/colab_cli/auth.py`). The shipped Space rootfs carries `keyring` 25.7.0
and `secretstorage`, but no Secret Service daemon: `etc/apk/world` has no
`dbus`/`gnome-keyring`, so every `colab` command warns that the OS keyring is unavailable and asks
for the copy-paste authorization code again.

The CLI is a terminal tool installed from a stopped Space's Settings, alongside the Chat
harnesses and terminal shells, as one more `CatalogEntry` whose install script ships in
`app/src/main/assets/install-scripts/google-colab-cli.sh`. A Space's processes run under proot as
the app's uid. Two constraints shape the missing pieces:

- A Space has no Secret Service or Android framework runtime of its own; the app process can
  reach Android Keystore, a Space process cannot at the Java API level.
- Sign-in is copy-paste OAuth (the cloud-SDK landing page and `token_usage=remote`), not a
  device-code poll. `GAP-179` measured that a full-screen browser over the app freezes it and
  kills its sockets; the pop-up window (`am start --windowingMode 5`) keeps the app foreground,
  and a pasted code needs no socket held open while the browser is in front anyway.

## Decision drivers

- Never patch upstream: use Python's `keyring` entry-point extension (`keyring.backends`), the
  interface upstream already consumes (`keyring.get_password/set_password/delete_password`).
- The token is secret at rest: protect it with Android's Keystore and never write plaintext in the
  Space's root or in the app's store.
- The install remains one more catalog entry and one shipped script: the generic
  `CatalogInstallsSection` UI, `CatalogInstallsViewModel` probe/install flow and
  `AssetInstallScripts` read stay unchanged.
- Credentials and sign-in stay the user's: the app and driver never type a Google password or
  authorization code, and the demo stops at the browser consent screen.
- Defense in depth: Android's per-app SELinux categories keep other apps out of the abstract
  socket, and the keyring additionally admits only connections whose peer uid is the app's own.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Patch `auth.py` to store a file | Simple | Forbidden; upstream token protection lost; a patch to keep on every update |
| Plain file keyring under the Space's `home/` | No app socket | Plaintext token on disk; upstream's own warning exists because this is unsafe |
| Space-side encryption with a key in the Space | Self-contained | The key sits beside the ciphertext in the same app-private tree; no hardware/in-app binding |
| **App-served abstract socket + Android Keystore** | Key never leaves Android Keystore; same mechanism as the existing per-Space proot spawn socket; Space-scoped and dies with the Space | Needs an app-service lifecycle and a tiny Python plugin |
| Open a browser from the Space | `colab url --open` appears seamless | A full-screen browser triggers `GAP-179`; a browser intent from a Space needs a new app surface |
| **`BROWSER` helper written by the install script** | `webbrowser.open` is the API upstream calls; prints the URL and says what to open | `--open` does not literally open a browser; it states the requirement plainly |
| Wrap `colab ssh` or leave `ssh` absent | No extra package | Image has neither `ssh` nor `ssh-keygen`; `colab ssh` would fail before upstream's own key guidance |
| **Install Alpine's `openssh-client` when absent** | `ssh`/`ssh-keygen` exist; upstream's own "no SSH public key, run ssh-keygen" message is actionable | About a few MiB in the Space; measured in the script's catalog size |

## Decision

**The app serves one keyring socket per running Space, named
`jupydroid-keyring-<spaceId>` in the abstract unix namespace, and the Space's Python keyring
plugin proxies to it.**

- `SpaceKeyringService` binds while the Space is in `JupyterSpaceServers.running` and closes
  before another Space's socket binds, reusing the lifecycle registry the spawn socket uses. A
  framed JSON request (`u32be` length + UTF-8 JSON, bounded to 1 MiB) carries `get`, `set` or
  `delete`; the reply is `found`/`missing`/`stored`/`deleted`/`failed`.
- **Every accepted keyring connection is admitted only when its peer uid is the app's own.**
  `SpaceKeyringService` builds a `SameUidPeerGate` over `LocalSocket.peerCredentials.uid` and
  `Process.myUid()` and passes its admission callback to `AbstractSocketListener`, which runs the
  gate on the accept loop before `serve` can see the socket - so the keyring handler cannot
  bypass it. A refused peer gets no bytes back: the listener records it and closes the socket, and
  `SpaceKeyringService` logs structured JSON with only the Space id and refused uid
  (`keyring.peer.refused`, fields `space` and `peerUid`), never token material. The sibling-proot
  spawn sockets keep the listener's default allow-all admission unchanged.
- `SpaceKeyringHandler` dispatches to `SpaceKeyringStore`, which maps `(service, username)` to
  the SHA-256 of the pair under `files/space-keyrings/<spaceId>/` and writes Base64 of the
  ciphertext atomically. `AndroidKeystoreCipher` uses AES-256-GCM with a non-exported
  AndroidKeyStore key (alias `jupydroid-space-keyring`, 12-byte IV prepended, 128-bit tag); a
  lost/tampered blob fails GCM authentication instead of returning bytes.
- `google-colab-cli.sh` installs `google-colab-cli==0.8.1` with the image's Python 3.12 into the
  Space's user base, installs `openssh-client` through `apk` only when `ssh`/`ssh-keygen` are
  absent, writes `jupydroid_keyring.py` and its `jupydroid_keyring-1.0.dist-info` entry point
  (`[keyring.backends] jupydroid = jupydroid_keyring`) into the user site, verifies that the
  selected backend is `JupydroidKeyring`, and writes `/usr/local/bin/jupydroid-open-url`.
- `SpaceRuntime` exports `BROWSER=/usr/local/bin/jupydroid-open-url` only when that helper exists
  on the Space's disk, so `colab url --open` prints the URL and says plainly to open it in the
  device browser, and a Space that never installed Colab carries neither the helper nor the
  variable.
- The copy-paste OAuth flow is upstream's unchanged URL and prompt; the device driver opens that
  URL with Chrome in freeform (`--windowingMode 5`) per the `GAP-179` measurement and stops at
  the consent screen. The user's pasted code exchanges for a token that is saved through the
  Space keyring, and a later command reads it without a new sign-in.

## Consequences

- A Space's Colab token survives Space stops, app kills and APK upgrades (it lives in the app's
  `files/space-keyrings/<spaceId>/`, encrypted by a Keystore key that is app-wide).
- The `jupydroid_keyring` plugin is generic on the Python side, but only the Colab CLI installs
  it today; another keyring-using terminal tool can reuse the same app service by shipping the
  same tiny plugin.
- Deleting a Space from the home removes its directory; its keyring files under
  `files/space-keyrings/` are orphaned until removed (the driver cleanup removes the scratch
  Space's), a cleanup follow-up if a general Space-delete hook is added.
- `colab ssh` has the `ssh` and `ssh-keygen` binaries but still needs the user to create a key
  (`ssh-keygen -t ed25519`) and a signed-in session before it can connect; without a key,
  upstream prints that guidance.
- Repro: `scripts/colab-cli-driver.sh` (steps `create`, `install`, `terminal`, `upgrade`,
  `relaunch`, `signin`, `uninstall`, `cleanup`) drives the tablet; `grep -rn "ADR-0247" docs/
  app/src/` finds this decision's citations.
