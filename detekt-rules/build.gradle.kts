// The repository's own detekt ruleset: the object-calisthenics rules the Working Agreement states
// (AGENTS.md code style) as predicates detekt can count. A plain JVM module — no Android plugin —
// because a ruleset jar runs on the build host's JVM inside detekt's own classpath.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

// Floors under the build-only `ktlint` classpath; the script carries the set and the reasons, and
// skips `androidLintTool` on modules that have none.
apply(from = "$rootDir/gradle/dependency-floors.gradle.kts")

// The exact version of every dependency, transitive ones included, is committed in
// `gradle.lockfile`, so a build never drifts and a scanner such as osv-scanner reads what ships.
dependencyLocking {
    lockAllConfigurations()
    lockMode.set(LockMode.STRICT)
}

kotlin {
    jvmToolchain(17)
    // A new compiler warning fails the build, like every other module.
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom("$rootDir/config/detekt/detekt.yml")
}

ktlint {
    android = false
}

dependencies {
    // detekt supplies the api — and the Kotlin PSI it exposes — on the runner's own classpath, so
    // the ruleset jar must not carry a second copy.
    compileOnly(libs.detekt.api)

    // `compileOnly` above does not reach the test classpath, so the api is named again beside
    // upstream's `compileContentForTest` harness.
    testImplementation(libs.detekt.api)
    testImplementation(libs.detekt.test.utils)
    testImplementation(libs.junit)

    // The module's own Kotlin passes the same gates it helps enforce: a project cannot depend on
    // itself, so the built jar goes on the plugin classpath by path, built first.
    detektPlugins(files(layout.buildDirectory.file("libs/detekt-rules.jar")).builtBy("jar"))
}
