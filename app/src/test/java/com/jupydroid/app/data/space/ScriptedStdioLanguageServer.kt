package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import kotlinx.serialization.json.JsonObject
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A [StdioLanguageServer] over a [ScriptedLanguageServer] - real pipes, framing and lifecycle. */
internal fun scriptedStdioLanguageServer(
  servers: MutableList<ScriptedLanguageServer>,
  requestTimeout: Duration = 30.seconds,
  spawn: (Space) -> ScriptedLanguageServer = { ScriptedLanguageServer().also(servers::add) },
  settings: suspend (kernel: String?) -> JsonObject = { JsonObject(emptyMap()) },
): StdioLanguageServer = StdioLanguageServer(
  installSpace = { InstalledSpace(File("/dev/null"), 7, false) },
  spawn = { space, _, kernel -> PylspStart(spawn(space), settings(kernel)) },
  requestTimeout = requestTimeout,
  log = SpaceLifecycleLog.Silent,
)
