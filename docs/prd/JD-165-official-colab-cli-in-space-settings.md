# JD-165 — The official Colab CLI installs from a Space's Settings and runs in its terminal

Milestone: `M14` · State: in-progress · Depends on: — · Closes: —

## Outcome

A stopped Space's Settings offers the official `google-colab-cli` (googlecolab/google-colab-cli,
Apache-2.0) in a Tools section beside Harnesses and Shells; installing it makes `colab` run in the
Space's terminal, the Space's keyring keeps the OAuth token across commands, and sign-in is completed
in the device's browser without the app being frozen behind it.

## Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The Tools row is drawn on open with "Checking…" until the probe answers; the install stream shows the script's output with the keep-open hint while it runs |
| Empty (with actionable CTA) | Not applicable: the catalog has one entry; a Space that never installed it shows its Tools row "Not installed" and offers Install, with no file from Colab on the Space's disk |
| Error (cause + recovery / retry) | Probe answer or install exit carries the tail of what failed; Install is offered again and the install script is idempotent (`pip` skips already-satisfied pins, plugin and helper are overwritten) |
| Success | The row reads "Installed" after the live probe finds `colab` on the Space's PATH; `colab version`, `colab --help`, `keyring get` and `colab new` run in the Space's terminal |
| Persisted after kill & relaunch | The probe re-reads the Space's disk after an app/Space restart and still reads "Installed"; the keyring plugin and encrypted token survive because `pkgs/` and the app's keyring store are kept, while rootfs updates keep `usr/local` (ADR-0231) |
| Layouts & accessibility | Portrait/one-pane and landscape/two-pane Settings dialog scroll to the Tools section; row is a 48 dp merged clickable header with expand/collapse state; Install button has its existing content description; light/dark follow the dialog's tokens |
| Paired follow-up (only if intentionally narrower than the whole workflow) | Completing Google consent with the user's account and then recording `colab new`, `colab exec`, a second command with no new sign-in and `colab stop` — the automated session drives to the browser consent screen and hands that step to the user |

## Demo

Run on **SM-X216B** (arm64 tablet), because the probe, install, keyring and `colab` execute inside
the Space's real proot shell and against the app's Android Keystore:

1. On a Space that never installed Colab, open its Settings: Tools offers "Colab CLI — Not
   installed"; expand it to see what it adds and the exact script bytes; no `colab` binary, keyring
   plugin or helper exists on the Space's disk.
2. Tap Install; the stream shows the pip install and plugin write; the row reads "Installed".
3. Open the terminal and run `colab new`: the CLI prints the cloud-SDK copy-paste authorization URL
   and waits for a code. Open it in Chrome as a pop-up (`adb shell am start --windowingMode 5 -a
   android.intent.action.VIEW -d '<url>'`), sign in with the user's account and copy the code shown
   on Google's landing page; return to the terminal and paste it at the prompt. The CLI exchanges
   the code and stores the token through the Space keyring.
4. Run `colab new` (or another command) again: no sign-in prompt; then pipe `print(1+1)` to
   `colab exec`, run a second `colab exec` with no new sign-in, and `colab stop`.
5. Kill the app and relaunch: the Tools row still answers "Installed", and a new terminal command
   finds the stored token without signing in again.
6. The Space that never installed Colab still shows "Not installed" and has no trace of the
   plugin, Hermes helper or keyring entries.

Every step's frames, snapshots, `maestro.log` and `logcat` are captured in the run's local
evidence directory (never committed; ADR-0132).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690` | PARTIAL | `packages/extensionmanager/src/model.ts:407`, `packages/extensionmanager-extension/src/index.ts` | A server-side extension manager can list and install/uninstall Python/npm extensions from the UI; no terminal CLI catalog and no OS keyring (credentials are server tokens) |
| `vscode@3f3380c` | PARTIAL | `src/vs/workbench/contrib/extensions/browser/extensionsWorkbenchService.ts:620`, `src/vs/platform/encryption/electron-main/encryptionMainService.ts:37` | Extensions view installs from a marketplace; secret storage encrypts via Electron `safeStorage` (OS keyring) and prompts when the keyring is missing |
| `vscode-jupyter@f01d80c` | ABSENT | `package.json` | Notebook/kernel extension with an "install packages" tool inside notebooks, not a terminal CLI installer or keyring |
| `intellij-community@406a27a` | PARTIAL | `platform/credential-store/src/ide/passwordSafe/PasswordSafe.kt:13`, `platform/credential-store-impl/src/ide/passwordSafe/impl/PasswordSafeImpl.kt` | Plugin marketplace installs IDE plugins; `PasswordSafe` abstracts credential storage over native/keePass backends, no terminal CLI catalog |
| `termux-app@3df69d1` | ABSENT | `app/src/main/java/com/termux/app/TermuxInstaller.java:60` | Installs only its bootstrap prefix; packages and CLIs are installed with `apt` inside the terminal; no settings catalog or OS-keyring bridge |
| `winlator@fb66541` | PARTIAL | `app/app/src/main/java/com/winlator/core/GeneralComponents.java:26,355` | Settings and config dialogs download/install versioned components (Wine/DXVK/Box64) into the container; no terminal CLI catalog or keyring |
| the shipped rootfs | PARTIAL | `usr/lib/python3.12/site-packages/keyring-25.7.0.dist-info/METADATA`, `usr/lib/python3.12/site-packages/keyring/backends/SecretService.py` | Python 3.12 and `keyring` 25.7.0 are present, but no Secret Service daemon (`dbus`/`gnome-keyring`) is in `etc/apk/world`, so the Linux backend is not viable; no Colab CLI is installed |

**Count:** 4 of 7 have an install UI of their own (all for app extensions/components, none for a terminal CLI); 2 of 7 (vscode, intellij) solve an OS-keyring abstraction, and the shipped rootfs ships the Python keyring API with no backend. What that says: the catalog contract already gives us the install UI, but the keyring backend must be supplied by the app/Space, as only VS Code and IntelliJ have platform keyring plumbing.

## Implementation inventory

### `jupyterlab@7f0e690`

| Concern | Files |
|---|---|
| Domain model | `packages/extensionmanager/src/model.ts` (`IEntry`, `ListModel.canManage`/`canInstall`) |
| Port / protocol | `packages/extensionmanager/src/model.ts:407` (`install`/`uninstall`/`performAction` over the server extension API) |
| Adapter | `packages/extensionmanager-extension/src/index.ts` |
| UI entry point | extension manager side panel (`packages/extensionmanager-extension/src/index.ts`) |
| Persisted state | server extension metadata, not local |
| Empty / error / loading states | model status and action result fields in `packages/extensionmanager/src/model.ts` |
| Accessibility specifics | standard JupyterLab dialog/panel |
| Edge cases it handles | installability (`can_install`), enable/disable, refresh listing |

### `vscode@3f3380c`

| Concern | Files |
|---|---|
| Domain model | `src/vs/workbench/contrib/extensions/browser/extensionsWorkbenchService.ts` |
| Port / protocol | `src/vs/platform/secrets/common/secrets.ts` (`ISecretStorageService`), `src/vs/platform/encryption/common/encryptionService.ts` |
| Adapter | `src/vs/workbench/services/secrets/electron-browser/secretStorageService.ts`, `src/vs/platform/encryption/electron-main/encryptionMainService.ts` |
| UI entry point | Extensions view, install/enable actions in `extensionsWorkbenchService.ts` |
| Persisted state | encrypted values in `IStorageService` under `secret://` |
| Empty / error / loading states | `NativeSecretStorageService.notifyOfNoEncryption()` explains missing OS keyring and offers plaintext fallback |
| Accessibility specifics | workbench extension list controls |
| Edge cases it handles | no OS keyring, Linux GNOME/KWallet provider selection, in-memory secret storage |

### `intellij-community@406a27a`

| Concern | Files |
|---|---|
| Domain model | `platform/credential-store/src/ide/passwordSafe/PasswordSafe.kt` |
| Port / protocol | `platform/credential-store-impl/src/ide/passwordSafe/impl/PasswordSafeImpl.kt` |
| Adapter | `platform/platform-impl/src/com/intellij/ide/passwordSafe/impl/providers/` |
| UI entry point | `platform/credential-store-ui/src/PasswordSafeConfigurable.kt` |
| Persisted state | provider-specific credential store |
| Empty / error / loading states | `PasswordSafeSettings.kt` provider selection and keepass password prompt |
| Accessibility specifics | standard settings UI |
| Edge cases it handles | platform keychain unavailable, master-password KeePass provider, memory-only mode |

### `winlator@fb66541`

| Concern | Files |
|---|---|
| Domain model | `app/app/src/main/java/com/winlator/core/GeneralComponents.java` (`Type`, `InstallMode`) |
| Port / protocol | download `index.txt` and versioned `.tzst` from `INSTALLABLE_COMPONENTS_URL` |
| Adapter | `extractFile`/`installFromPackagedFile` in `GeneralComponents.java` |
| UI entry point | `SettingsFragment.java` and config dialogs' spinners (`initViews`) |
| Persisted state | `files/installed_components/<type>` |
| Empty / error / loading states | spinner entry lists and download callbacks |
| Accessibility specifics | standard Android Spinner/dialog |
| Edge cases it handles | packaged vs downloaded components, version equality |

### Shipped rootfs

| Concern | Files |
|---|---|
| Python runtime | `usr/bin/python3.12`, `jupydroid_usersite.pth` (adds `pkgs/` user site) |
| Keyring API | `usr/lib/python3.12/site-packages/keyring/` 25.7.0, `keyring-25.7.0.dist-info/entry_points.txt` (`keyring.backends` group) |
| Missing backend | `usr/lib/python3.12/site-packages/keyring/backends/SecretService.py` needs D-Bus/Secret Service; `etc/apk/world` has no dbus/gnome-keyring |
| Colab CLI | absent |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the catalog entry lives | new variant of an existing model vs new `Tool` `CatalogEntry` | a variant would edit existing catalogs/consumer switch | **a new `TerminalTool` implementing `CatalogEntry`** with its own catalog, added to `SpaceSettingsDialog` and a third keyed ViewModel; install machinery and section composable untouched (open–closed) |
| Keyring backend | patch upstream to use a file; set `PYTHON_KEYRING_BACKEND` to a custom class in `pkgs`; a keyring plugin package installed by the script | patching upstream is forbidden; a file backend stores plaintext unless app-encrypted; plugin is upstream's own extension point | **our keyring entry-point plugin** installed into the Space's user site; it proxies to an app-served abstract-namespace socket backed by **Android Keystore AES-GCM**; ciphertext stored under the app's `files/` keyed by Space; every accepted connection is admitted only when `LocalSocket.peerCredentials.uid` equals `Process.myUid()` |
| Browser OAuth | localhost callback / device poll; copy-paste cloud-SDK flow | GAP-179 freezes a backgrounded app and kills sockets; localhost redirect impossible in Space | **upstream copy-paste OAuth unchanged**; driver opens the printed URL in Chrome `--windowingMode 5`; the pasted code needs no socket alive while Chrome is open |
| `colab url --open` | silently fail; app socket to open full-screen Chrome; a helper that states the requirement | full-screen Chrome triggers GAP-179; direct intent from Space needs new app surface | **a `BROWSER` helper written by the install script** (exported only when present) that prints the URL and says to open it in the device's browser; `colab ssh` gets Alpine's `openssh-client` in the same script so `ssh-keygen`/`ssh` exist and upstream's own "no SSH public key" guidance is actionable |
| Install source & pin | Git checkout at 8ba63ff; PyPI `google-colab-cli==0.8.1` | Git installs VCS metadata and needs git; 0.8.1 is the release whose `auth.py` equals 8ba63ff (auth.py unchanged between v0.8.1 and 8ba63ff) | **PyPI `google-colab-cli==0.8.1`** with Python 3.12 from the image, pinned and reproducible |

## Gap analysis — what we already have vs the references

Read our own code first, and the install catalog's own decisions
([ADR-0168](../adr/0168-a-chat-harness-installs-from-data-the-app-ships-through-a-bounded-space-shell.md),
[ADR-0231](../adr/0231-a-space-owns-its-usr-local-and-apk-restores-what-it-recorded.md)).

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Install catalog + section | `CatalogEntry.kt`, `CatalogInstallsSection.kt`, `CatalogInstallsViewModel.kt`, `AssetInstallScripts.kt` | `winlator@fb66541 app/app/src/main/java/com/winlator/core/GeneralComponents.java` | present and complete for harnesses/shells; no Tools section or colab entry |
| Install script pipeline | `app/src/main/assets/install-scripts/*.sh` | `jupyterlab@7f0e690 packages/extensionmanager/src/model.ts:407` | present; extends by adding `google-colab-cli.sh` and `TerminalTool` catalog |
| Space-lived service socket | `watchSiblingProotSpawns` / `SocketProotLauncherService` | `vscode@3f3380c src/vs/platform/secrets/common/secrets.ts` | present for proot spawn; no keyring service |
| Keyring in Space | rootfs ships `keyring 25.7.0` with no viable Linux backend | `intellij-community@406a27a platform/credential-store/src/ide/passwordSafe/PasswordSafe.kt` | absent; upstream `colab` warns and re-prompts every command |
| Browser sign-in | no app URL opener for Space CLIs; copy-paste flow prints URL | `colab-vscode@96e2358 src/auth/flows/proxied.ts` (popup/redirect prompt in editor) | absent; driver uses `--windowingMode 5` per GAP-179 measurement |
| `colab url --open` / `colab ssh` | absent | Colab CLI upstream `colab_cli/utils.py:52` / `commands/ssh.py` | absent; needs helper/openssh-client so they work or state needs |

## Deviations

- Upstream's desktop browser launch (`webbrowser.open`) has no desktop here; the Space gets a
  `BROWSER` helper that prints the URL and names what to do, rather than opening a full-screen
  browser that GAP-179 measured freezes the app.
- The OAuth token is encrypted with Android Keystore in the app process instead of a desktop OS
  keyring; the Space's Python `keyring` API is the plugin point and never stores plaintext in the
  Space root.
- `colab` is a terminal tool, not a Colab-runtime-as-kernel: it is not wired into kernel discovery
  or notebook sessions.

## Open decisions

None pending design. The remaining user step (Google consent on the tablet with the user's own
account) is recorded in the PRD demo and the handoff report, not a design question.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `TerminalTool.kt` (`TerminalTool`, `TERMINAL_TOOL_CATALOG`) |
| `domain/port` | unchanged (`CatalogEntry` and `InstallScripts` already cover it) |
| `data/space` | `SpaceKeyringProtocol.kt`, `SpaceKeyringStore.kt`, `SpaceKeyringService.kt`, `SpaceKeyringPeerGate.kt`, `AbstractSocketListener.kt`, `AndroidKeystoreCipher.kt`, `AndroidBaseSpace.kt` (`watchSpaceKeyrings`), `SpaceRuntime.kt` (optional `BROWSER` helper export) |
| `data/asset` | `app/src/main/assets/install-scripts/google-colab-cli.sh` |
| `data/fake` | no new port; existing `FakeInstallScripts`/`FakeSpaceShell` cover UI tests |
| `ui/spaces` | `SpaceSettingsDialog.kt` (`Tools` section), `SpacesHomeScreen.kt` (third ViewModel), `CatalogInstallsSection.kt` (`SPACE_TOOLS_TAG`) |
| `di/AppContainer` | no new port; watcher starts beside existing Space services |
| unit tests | `ToolTest.kt`, `SpaceKeyringProtocolTest.kt`, `SpaceKeyringStoreTest.kt`, `SpaceKeyringHandlerTest.kt`, `SpaceKeyringPeerGateTest.kt`, `SpaceRuntimeTest.kt`, `InstallScriptAssetsTest`/`InstallScriptsContract` updates |
| instrumented tests | `SpaceSettingsDialogToolsTest.kt`, `AndroidKeystoreCipherDeviceTest.kt`, `SpaceKeyringServiceDeviceTest.kt` |
| `.maestro/` flow + `scripts/` driver | `.maestro/colab-cli-part*.yaml`, `.maestro/fixtures/colab-cli/`, `scripts/colab-cli-driver.sh` |

## Tasks

- [x] T1 — write this PRD and link it from the backlog row. Commit `docs(prd): the official Colab CLI installs from Space Settings`.
- [x] T2 — the app-served Space keyring: pure protocol codec and request handler, encrypted file store with a pluggable cipher, Android Keystore AES-GCM cipher, abstract-socket service bound while a Space runs (`watchSpaceKeyrings`) with the same-uid peer check on every accepted connection, unit tests with a fake cipher and instrumented tests for the real Keystore/socket. Part of the feature commit.
- [x] T3 — Tools catalog and install: `TerminalTool`/`TERMINAL_TOOL_CATALOG`, `google-colab-cli.sh` (pin `google-colab-cli==0.8.1`, write the `jupydroid` keyring plugin into the user site, install `openssh-client` when absent, write the `BROWSER` helper), `SpaceRuntime` conditional `BROWSER`, `SpaceSettingsDialog` Tools section and third ViewModel, unit tests + `SpaceSettingsDialogToolsTest`, measurement of installed size on the tablet and the catalog's `whatItAdds` filled from it. Part of the feature commit.
- [x] T4 — driver and Maestro flows for the demo: a scratch Space created and deleted by the driver, Settings install and streaming, terminal run to the OAuth URL/consent screen, keyring round-trip showing the token file has no plaintext, second-command no-sign-in check using the stored token, and a never-installed Space with no trace; run on SM-X216B under short `devjob --device R9XX6051KZZ` holds and capture frames locally outside the tree. Part of the feature commit.
- [x] T5 — decision record for the keyring and browser/ssh integration (`ADR-0247`), plus the handoff report of the consent-screen stop. Part of the feature commit.
- [ ] T6 (user step, blocks `shipped`) — finish Google consent in the tablet browser with the user's account, then run `colab new`, pipe `print(1+1)` to `colab exec`, run a second command with no new sign-in and `colab stop`; record the result and remove the PRD when the item ships.

## Out of scope

- Colab runtime as a Jupyter kernel or notebook provider (unscheduled; this item is only the terminal CLI).
- Community wrappers for the Colab CLI; only `googlecolab/google-colab-cli` is installed.
- Fixing GAP-179's foreground-service/socket lifetime itself; this item's sign-in avoids needing a
  live socket while the browser covers the app, and the pop-up window keeps the app foreground.
- Android Keystore protection for any other Space credential; the keyring plugin is scoped to
  `google-colab-cli`'s keyring service calls through the generic backend.
