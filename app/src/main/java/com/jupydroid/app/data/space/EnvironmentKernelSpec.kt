package com.jupydroid.app.data.space

/**
 * One registered environment's kernel: the spec [name], the [interpreter] it starts, the
 * [displayName] the picker shows, and whether [isGnu] selects the glibc environment split.
 *
 * ```
 * SpaceKernelSpec.installEnvironment(
 *   spaceDir,
 *   EnvironmentKernelSpec("stats", "/envs/stats/bin/python", "Python (stats)", isGnu = false),
 * )
 * ```
 */
data class EnvironmentKernelSpec(val name: String, val interpreter: String, val displayName: String, val isGnu: Boolean)
