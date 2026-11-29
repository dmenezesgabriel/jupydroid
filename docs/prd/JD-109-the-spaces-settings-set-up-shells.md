# JD-109 — The Space's settings set up shells the way they set up harnesses

Milestone: `M13` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A user who opens a stopped Space's Settings sees a **Shells** section beside the Harnesses one:
a `zsh` row that probes the Space's disk live, expands to the exact install script that will run,
and streams its install's output into the row. The script `apk add`s `zsh`, `oh-my-zsh` and
`zsh-autosuggestions` — all three real Alpine packages, measured below — and writes the Space's
`~/.zshrc`, so the next terminal opens zsh already configured and suggesting. **Installing a
catalog shell makes it the Space's default in the same act** — the install's completion lands
the pick (Shell field and `SHELL` update with it), so nothing else is required: no second
visit to Settings, no separate save. The Shell field stays for *changing* the default later;
it offers `sh` plus every installed catalog shell, and a picked shell lands in terminado's
`shell_command` and the Space's `SHELL` on the next start.

## Demo

A numbered script a human runs from a cold start, on the arm64 tablet (`SM-X216B`): the probe,
the install and the terminal all exec inside the Space's real proot shell, which only arm64
ships a rootfs for — on x86_64 the emulator would prove nothing about any of them.

1. Cold start, Base stopped, open its Settings: the Shells row answers `Not installed`; expand it
   to the script's exact bytes; the Shell field offers `sh` only.
2. Install zsh: the run's tail streams into the row, the keep-open hint shows, the row re-probes
   to `Installed` — and the Shell field already reads `zsh`: the install landed the default in
   the same act, with no second visit and no separate save.
3. Run Base, open a terminal: the prompt is zsh's; `echo $SHELL` prints `/bin/zsh`; type the head
   of a command the history already holds and the autosuggestion greys in — a frame per step.
   Nothing was configured by hand beyond tapping Install.
4. Kill the app and relaunch: the Shells row still says `Installed`, the Shell field still reads
   zsh, a new terminal still opens zsh.

The item is not `shipped` until this has been run on that device, with screenshots, snapshots and
`maestro.log` under `evidence/<flow>/` (local, never committed — ADR-0132). The frames are the
evidence for the autosuggestion: a green log alone has gone green against the wrong thing before.

## Measured — 2026-11-28, Alpine package index v3.23 / aarch64 (pkgs.alpinelinux.org)

| Question | Answer |
|---|---|
| `zsh` | `5.9-r6`, repo **main** — the image's own channel |
| `oh-my-zsh` | `0_git20250718-r1`, repo **community** — enabled on the `alpine:3.23` base the image builds from |
| `zsh-autosuggestions` | `0.7.1-r0`, repo **community** |
| oh-my-zsh's layout | `/usr/share/oh-my-zsh/oh-my-zsh.sh` + `lib/`, `plugins/`, `themes/`, `custom/` — a system tree, apk-owned |
| the plugin's layout | `/usr/share/zsh/plugins/zsh-autosuggestions/{zsh-autosuggestions.zsh,zsh-autosuggestions.plugin.zsh}` — *outside* oh-my-zsh's tree, so `.zshrc` sources it directly rather than through `plugins=(…)` |
| where `$HOME` lands | the workspace `/home/jupydroid` (`SpaceRuntime.environment`) — `.zshrc` and `.oh-my-zsh` write into the Space's own disk, invisible to the explorer because `ContentsManager.allow_hidden` stays false |
| zsh consumers beyond the terminal | `SHELL` is also `pexpect`'s shell for a cell's `!ls` escape and IPython's `executable` for `files = !ls` (`IPython/utils/_process_common.py:86-90`, named in `SpaceRuntime.kt`) — a Space picking zsh gets it there too, at no extra wiring |

Everything the install needs is `apk`: no git clone, no curl pipe, no writable framework dir —
the same native mechanism the harness scripts already use for Node (`assets/chat-harnesses/
claude-agent-acp.sh`), and the answer the "native first" rule prefers over a fetched tarball.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | PARTIAL | `packages/terminal-extension/schema/plugin.json`, `jupyter_server_terminals/app.py` (in the rootfs) | The Terminal settings panel covers font/theme/scrollback/paste — **no shell key anywhere in the schema**; the shell is server-side only: `terminado_settings.shell_command`, resolving `[os.environ.get("SHELL") or which("sh")]` when unpinned |
| `vscode` | FULL | `src/vs/platform/terminal/node/terminalProfiles.ts`, `workbench/contrib/terminal/browser/terminalProfileService.ts`, `terminalProfileQuickpick.ts` | Named profiles per platform (`terminal.integrated.profiles.linux`) + `defaultProfile.linux`; auto-detection reads `/etc/shells` (`UnixShellsPath`) and validates each candidate path exists before offering it |
| `vscode-jupyter` | ABSENT | — | No terminal surface at all — the only shell mentions are `%%script`/`%%bash` magic language names (`src/platform/common/constants.ts`) |
| `intellij-community` | FULL | `plugins/terminal/src/.../TerminalProjectOptionsProvider.kt`, `TerminalLocalOptions` | A "Shell path" text setting: per-project when the project is trusted, else the app-local option; blank falls back to `defaultShellPath()` |
| `termux-app` | FULL | `termux-shared/.../command/runner/terminal/TermuxSession.java`, `UnixShellEnvironment.LOGIN_SHELL_BINARIES` | No picker — resolution is a fixed probe order `{"login","bash","zsh","fish","sh"}`, first executable on disk wins; shells arrive via `pkg install` |
| `winlator` | ABSENT | — | Its "shell" hits are Windows shell32/registry strings (`XServerDisplayActivity`, `WineUtils`) — containers have no POSIX-shell concept |
| the shipped rootfs | ABSENT | `tools/rootfs/Dockerfile` | busybox `sh` only; `git`, `python3`+certifi are in the image, and the community repo comes with the `alpine:3.23` base |

**Count:** 3 of 7 implement the whole thing (a picker over installed shells), 1 the server
setting it fronts. The split matters: VS Code and IntelliJ pick a shell **among installed
ones** — VS Code validates the binary exists before offering it — while Termux installs shells
and resolves in a fixed order. We do both halves, which neither JupyterLab nor Termux does.

## Implementation inventory

### vscode@3f3380c668d07649b953eb8278354b2f263ea6ff

| Concern | Files |
|---|---|
| Detection of installed shells | `src/vs/platform/terminal/node/terminalProfiles.ts` — `detectAvailableProfiles`, `UnixShellsPath = '/etc/shells'`, `validateProfilePaths` (existence-checked before a profile is offered) |
| The pick + its persistence | `src/vs/workbench/contrib/terminal/browser/terminalProfileService.ts`, `terminalProfileResolverService.ts` — `defaultProfile` per OS key |
| The chooser UI | `src/vs/workbench/contrib/terminal/browser/terminalProfileQuickpick.ts` — "Select Default Profile" quickpick over validated profiles |
| Settings schema | `src/vs/workbench/contrib/terminal/common/terminal.ts` — `TerminalSettingId.ProfilesLinux`, `DefaultProfileLinux` |

### intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5

| Concern | Files |
|---|---|
| The setting | `plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalProjectOptionsProvider.kt` — `shellPath`, `shellPathWithoutDefault`, `defaultShellPath()` fallback |
| App-level fallback | `TerminalLocalOptions` (same file) — the value used when the project has none |
| Per-project vs global | `isProjectLevelShellPath` — project setting wins only for trusted projects |

### termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4

| Concern | Files |
|---|---|
| Shell resolution | `termux-shared/.../runner/terminal/TermuxSession.java` (`execute` — the `executable == null` probe) |
| The probe order | `termux-shared/.../environment/UnixShellEnvironment.java` — `LOGIN_SHELL_BINARIES`, `canExecute` per candidate |
| Failsafe | `TermuxSession.java` — `/system/bin/sh` when nothing matches |

### jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12 + the shipped rootfs

| Concern | Files |
|---|---|
| What the Terminal panel covers | `packages/terminal-extension/schema/plugin.json` — font/theme/scrollback/`pasteWithCtrlV`/`macOptionIsMeta`; no shell key |
| How the shell is really picked | `usr/lib/python3.12/site-packages/jupyter_server_terminals/app.py` (`initialize_configurables` — `shell_command` or `SHELL` or `which("sh")`, `-l` appended only when unset) and `terminado` |

**Where the references disagree, the disagreement is the decision:**

- **Free-text shell path vs a picker over detected shells.** IntelliJ accepts any `shellPath`
  string; VS Code only offers validated installs. A free path in a Space has no `/etc/shells`
  to enumerate and nothing to say of it — our picker follows VS Code: choices are catalog
  shells the probe found installed, and a stored pick the disk no longer has reads "missing"
  and falls back at launch, the same contract `defaultKernel` already keeps
  (`effectiveDefaultKernel`, `missingKernelLabel`).
- **`SHELL` the env var vs `shell_command` the server setting.** Termux and Jupyter Server both
  consult `SHELL` first; our `shell_command` pin makes that belt irrelevant for terminals but
  load-bearing for `!ls` escapes — the setting writes both, from one stored value, so the two
  can never disagree.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| How zsh + omz + the plugin arrive | (a) `apk add zsh oh-my-zsh zsh-autosuggestions` — measured above, all on v3.23/aarch64; (b) git-clone oh-my-zsh + the plugin into `$HOME` (the upstream INSTALL.md route) | (a) is the Space's package manager doing one thing; (b) is a download the script then owns — self-update prompts, an unmanaged tree, network surface | **apk for all three.** `ZSH=/usr/share/oh-my-zsh`, the plugin `source`d from `/usr/share/zsh/plugins/…`, `DISABLE_AUTO_UPDATE`/`DISABLE_UPDATE_PROMPT` set because apk owns the tree — omz's self-pull would write into a package-managed dir |
| Where `.zshrc` comes from | (a) the install script writes `$HOME/.zshrc` when absent; (b) always overwrite; (c) `ZDOTDIR` redirect to an app-owned dir | (b) shreds a user's own edits on a re-run; (c) hides the file a zsh user expects to edit | **Write only when absent.** A `.zshrc` the user wrote in the terminal is theirs; a re-run repairs the packages, not their rc. `HOME` is the workspace — the file is hidden from the explorer (`allow_hidden` stays false) but sits where `zsh` reads it |
| The picker vs the probe | (a) choices = catalog shells whose row probe answered Installed (+ `sh` always); (b) a second, disk-side `File.exists` check feeding the field | (b) duplicates what the probe already answers and adds a port for "is a file in this root" | **The probe is the one source.** The field reads the same `SpaceShellsState` rows the section draws; `effectiveTerminalShell` re-verifies on disk at launch anyway, so a probe gone stale between dialog and start still falls back correctly |
| Section machinery | (a) extract the shared mechanism: `SpaceHarnessesViewModel`/`SpaceHarnessesSection`/`HarnessInstallArea` (~570 lines) already do exactly "catalog row → probe → expand script → stream install"; (b) a parallel `SpaceShells*` near-copy | (b) doubles a tested, measured surface forever — every fix lands twice, which the no-duplication rule exists to refuse | **Extract.** A catalog-agnostic `InstallableEntry` contract (id, name, executable, `whatItAdds`, `probeScript`, `presenceFromProbe`, script asset) plus a generalized VM/section/area; `ChatHarness` and `TerminalShell` both implement it. The refactor is covered by the harness suite, which reruns unchanged |
| `SHELL` for `!` escapes | (a) the picked shell sets `SHELL` everywhere the env name is read; (b) terminals get the pick but kernels keep `sh` | (b) splits one setting into two truths | **One value, both writers.** `SpaceRuntime.environment` and `jupyterServerArgs` take the resolved in-root path; `!ls`/capture escapes under zsh run the same POSIX commands they did under `sh` |
| Picked-but-deleted shell | (a) fail the start; (b) `effectiveTerminalShell(stored, exists)` → `sh`, with a `(missing)` label and fallback note | (a) bricks the terminal over an `apk del` | **Fallback, the `defaultKernel` contract verbatim** — the field shows `zsh (missing)`, the Space row can carry the note, the server starts `sh` |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Catalog install rows (probe → script → streamed install) | `ui/spaces/SpaceHarnesses{Section,ViewModel}.kt`, `HarnessInstallArea.kt` — harness-specific by name, generic in shape | — | present but **bound to `ChatHarness`**: nothing a `TerminalShell` can implement — the extract named above is the gap |
| Which shell the terminal opens | `data/space/InRootPrograms.kt` (`SPACE_SHELL`), `JupyterServerLauncher.kt:309` (`shell_command`), `SpaceRuntime.kt` (`SHELL`) | `jupyter_server_terminals/app.py` `initialize_configurables`; vscode `terminalProfiles.ts` | present but **hardcoded**: one constant in three readers, no setting, no per-Space answer |
| A place for the pick | `domain/model/SpaceConfig.kt` (`SpaceSettings`), `data/disk/DiskSpaceRepository.kt` (`StoredSpaceSettings`), `ui/spaces/SpaceDefaultKernelField.kt` | intellij `TerminalProjectOptionsProvider.shellPath` | absent — a new `terminalShell` field on `SpaceSettings`, serialized defaulted |
| The scripts port | `domain/port/HarnessScripts.kt` + `data/asset/AssetHarnessScripts.kt` + `data/fake/` — same shape a shell needs | — | present but harness-named; the extract folds it into one `InstallScripts` port over `assets/install-scripts/<id>.sh` |
| A catalog of shells | — | termux `LOGIN_SHELL_BINARIES`; vscode `/etc/shells` detection | absent — `TERMINAL_SHELL_CATALOG` (`sh` always-installed, `zsh` installable) as data, like `CHAT_HARNESS_CATALOG` |
| Installed-shell detection | `ChatHarnessProbe.probeScript`/`presenceFromProbe` — `command -v` + bounded `--version` + markers | vscode `validateProfilePaths` | present in shape; the shell probe is the same question minus the persona's version range — `zsh --version` still bounded, since a hung binary must not hold the probe open |

State plainly: the pattern and the plumbing exist; what is absent is the shell catalog, the
setting, and the one stored value reaching `SHELL` and `shell_command`.

## Deviations

- **The install is apk, not the upstream git-clone.** oh-my-zsh's own docs install by curl-pipe or
  clone; the Space's package manager ships the same three things versioned and verifiable, and the
  script stays an `apk add` plus a `.zshrc` — no fetched framework to own. Stated in the script's
  comment at the point it applies.
- **No `/etc/shells` enumeration.** VS Code's detection needs it; the Space's catalog is the
  deliberate, greppable equivalent — a shell enters the picker by joining `TERMINAL_SHELL_CATALOG`
  and answering its probe, not by landing in a file the image does not read.
- **`oh-my-zsh` self-update is switched off** in the `.zshrc` the script writes — the package owns
  the tree it would pull over.
- **`ZDOTDIR` is not used.** `HOME` already resolves to the Space's workspace; a second env var
  would split "where zsh looks" from "where the home is" for a file the user is meant to own.

## Open decisions

- **The probe's honest answer for "ready".** Does `Installed` mean only `command -v zsh` +
  `--version`, or also `.zshrc` present and the plugin's file on disk? The probe script decides in
  T1 — the lean reading: the probe asks the executable's question (its own shape of the harness
  probe), and readiness is the install script's self-check, matching how a harness row never
  verifies the persona loads.
- **`zsh` in `CHAT_HARNESS_CATALOG`-order or by install state.** The catalog lists `sh` first
  (always present) then `zsh`; the section draws catalog order, the picker offers installed-only —
  verified in T4's flow rather than reasoned about here.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `TerminalShell.kt` (entry + `TERMINAL_SHELL_CATALOG` + `probeScript`/`presenceFromProbe` + `DEFAULT_TERMINAL_SHELL` + `effectiveTerminalShell`), `CatalogEntry.kt` (the shared installable contract, extract), `SpaceConfig.kt` (`SpaceSettings.terminalShell` + `requireValidSpaceSettings` rule), `ChatHarness.kt` (implements the contract) |
| `domain/port` | `InstallScripts.kt` (extract of `HarnessScripts`; `installScript(entry)`) |
| `data/<mechanism>` | `data/asset/AssetInstallScripts.kt`; `data/space/` — `SpaceRuntime` (`SHELL` from the resolved shell), `JupyterServerLauncher` (`shell_command` + `effectiveTerminalShell` at start), `AndroidSpaceRuntime.kt`/`AndroidBaseSpace.kt`/`ProotSpaceShell.kt` (resolution plumbed through the `spaceRuntime` helper) |
| `data/fake` | `FakeInstallScripts.kt`, plus the fake/default in `AppContainer` |
| `ui/<screen>` | `ui/spaces/` — `CatalogInstallsSection.kt` + `CatalogInstallsViewModel.kt` + `CatalogInstallArea.kt` (extracts of the harness trio), `SpaceDefaultShellField.kt`, `SpaceSettingsDialog.kt`, `SpacesHomeScreen.kt` |
| `di/AppContainer` | `terminalShellScripts` default wiring |
| assets | `app/src/main/assets/install-scripts/{opencode,claude-agent-acp,zsh}.sh` (the two moved, `zsh.sh` new) |
| unit tests | `TerminalShellTest`, `EffectiveTerminalShellTest`, `SpaceConfigTest` (validation round-trip), `DiskSpaceRepositoryTest` (stored default), `CatalogInstallsViewModelTest`, `JupyterServerArgsTest` (`shell_command` lands the pick), `SpaceRuntimeTest` (`SHELL`) |
| instrumented tests | `SpaceSettingsDialogShellsTest` — there is something visible to press on the row, the field, the pick |
| `.maestro/` flow + `scripts/` driver | `shell-install-part1-*.yaml` … mirroring `chat-harness-install-part*.yaml` + `scripts/chat-harness-install-driver.sh` |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] T1 — **The contract + the catalog, domain-only.** `CatalogEntry` extracted (ChatHarness
  implements it, harness suite stays green), `TerminalShell` + `TERMINAL_SHELL_CATALOG`, the
  probe script and its parser, `DEFAULT_TERMINAL_SHELL`, `effectiveTerminalShell`, and
  `SpaceSettings.terminalShell` with its validation and serialization defaults.
- [x] T2 — **The scripts port + `zsh.sh`.** `InstallScripts` extracted (asset dir renamed to
  `install-scripts/`, harness assets move byte-identical), `AssetInstallScripts`,
  `FakeInstallScripts`, `AppContainer` wiring, and `assets/install-scripts/zsh.sh` — `apk add`
  of the three packages, the `.zshrc` written only when absent, the self-check.
- [x] T3 — **The pick reaches the server.** `effectiveTerminalShell` into `jupyterServerArgs`
  (`shell_command`) and `SpaceRuntime` (`SHELL`), resolved once per start; `SpaceDefaultShellField`
  in the dialog offering installed catalog shells, Save persisting the pick.
- [x] T4 — **The Shells section.** `CatalogInstallsViewModel`/`CatalogInstallsSection`/
  `CatalogInstallArea` extracted over the contract, the harness trio rewritten onto it, the
  Shells section wired into the dialog and `SpacesHomeScreen`; instrumented test for the row,
  field and pick being pressable.
- [ ] T5 — **The flow and the demo.** Maestro flows + `scripts/` driver mirroring the harness
  suite; the Demo run on `SM-X216B` with frames into `evidence/<flow>/`, the commit body naming
  the flow and what it showed.

## Out of scope

- Other shells (`fish`, a `bash` login setup): the catalog takes them the day one is measured —
  "the only shell shipping now" is deliberate.
- An oh-my-zsh theme/plugin picker, or a `.zshrc` editor: the user edits their own rc in the
  terminal, which is where zsh users live.
- A per-terminal shell choice or a session-lifetime override: the setting is per-Space and read
  at start, like every other `SpaceSettings` field.
- Login-shell semantics (`chsh`, `-l`, `passwd`): a terminal here is never a login shell — the
  `-l` append is already refused at the server (`JupyterServerLauncher.kt`), and nothing changes that.
- `zsh-syntax-highlighting` and friends: autosuggestions is the measured plugin; siblings join
  the script the day they are asked for.
