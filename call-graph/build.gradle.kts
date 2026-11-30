// The repository's own call-graph walker: a plain JVM module that resolves Kotlin calls with the
// Kotlin Analysis API, so an entry point can be traced to its leaves. A measurement, never a device
// artifact — it runs on the build host, like `:detekt-rules`.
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
    // detekt's own Analysis API distribution: the `Ka*` API and its FIR implementation ship as
    // `detekt-kotlin-analysis-api`, and the standalone session builder as its `-standalone`
    // sibling. `kotlin-compiler` supplies the project environment the session boots on. All three
    // are already on the build host's detekt classpath, so the walker adds no new dependency
    // family — only its own lockfile entry.
    implementation(libs.detekt.analysis.api)
    implementation(libs.detekt.analysis.api.standalone)
    implementation(libs.kotlin.compiler)

    testImplementation(libs.junit)

    // The shared `config/detekt/detekt.yml` carries the `jupydroid` ruleset, so the module must
    // load it to be analysed by the same rules it helps the repository keep.
    detektPlugins(project(":detekt-rules"))
}

// The measurement's entry point: `scripts/gradlew-jbr :call-graph:walk --args "<entry point>"`.
// It runs from the repository root so the walker's relative paths are the tree's own.
tasks.register<JavaExec>("walk") {
    group = "verification"
    description = "Prints the entry-point census and walks one entry point to its leaves."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.jupydroid.callgraph.CallGraphMainKt")
    workingDir = rootDir
}
