package com.jupydroid.detekt

import dev.detekt.api.Config

/**
 * A `Config` over a literal map, for rule tests that exercise a non-default option
 * (`allowedDepth`, `builderTypes`, `abbreviations`). alpha.5's `detekt-test-utils` ships no
 * config fake — `detekt-test` holds `lintWithContext` but is unusable at alpha.5
 * (`gradle/libs.versions.toml`).
 */
class MapConfig(private val values: Map<String, Any>) : Config {
  override val parent: Config? = null

  override fun subConfig(key: String): Config = this

  override fun subConfigKeys(): Set<String> = values.keys

  @Suppress("UNCHECKED_CAST")
  override fun <T : Any> valueOrNull(key: String): T? = values[key] as T?
}
