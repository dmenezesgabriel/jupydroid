package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeAppIconRepository
import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.data.fake.FakeExplorerSettingsRepository
import com.jupydroid.app.data.fake.FakeLauncherSettingsRepository
import com.jupydroid.app.data.fake.FakePlatformNightMode
import com.jupydroid.app.data.fake.FakeTerminalSettingsRepository
import com.jupydroid.app.data.fake.FakeThemeSettingsRepository
import com.jupydroid.app.domain.port.AppIconRepository
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import com.jupydroid.app.domain.port.LauncherSettingsRepository
import com.jupydroid.app.domain.port.PlatformNightMode
import com.jupydroid.app.domain.port.TerminalSettingsRepository
import com.jupydroid.app.domain.port.ThemeSettingsRepository

/**
 * The process-lifetime settings the app reads and writes, each defaulting to its fake.
 *
 * They are preferences rather than Space-backed ports: every screen shares one value for the
 * process, and [themeSettings]' choice is handed to the platform through [platformNightMode].
 */
data class AppSettingsPorts(
  /**
   * The app-wide editor preferences - `notebook:toggle-autoclosing-brackets` today, grown
   * rather than replaced. Read by every notebook and file editor alike, which is what "universal"
   * means (`fileeditor:toggle-autoclosing-brackets-universal`).
   */
  val editorSettings: EditorSettingsRepository = FakeEditorSettingsRepository(),
  /** The app-wide terminal preferences - the font size 3c adds. */
  val terminalSettings: TerminalSettingsRepository = FakeTerminalSettingsRepository(),
  /**
   * The app-wide explorer preferences - whether the Recents section is shut, which the reference
   * persists on every change (`viewContainerModel.ts:456-461`).
   */
  val explorerSettings: ExplorerSettingsRepository = FakeExplorerSettingsRepository(),
  /** The app-wide theme preference - System/Light/Dark, 3. */
  val themeSettings: ThemeSettingsRepository = FakeThemeSettingsRepository(),
  /** Where [themeSettings]' choice is handed down, so what the platform draws follows it too. */
  val platformNightMode: PlatformNightMode = FakePlatformNightMode(),
  /**
   * The launcher bookkeeping - whether it has ever presented itself, which is what keeps the
   * one-pane first-run push a once-only act. At two panes the reference's
   * `maybeCreate` fills an empty main area unconditionally and needs no flag.
   */
  val launcherSettings: LauncherSettingsRepository = FakeLauncherSettingsRepository(),
  /**
   * Which of the two launcher icons the app wears - the platform's component state is the record,
   * so the Settings row reads and writes it through this rather than a settings file.
   */
  val appIcon: AppIconRepository = FakeAppIconRepository(),
)
