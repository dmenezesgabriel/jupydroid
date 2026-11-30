pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "Jupydroid"
include(":app")
// Extensions are modules beside `:app`, built against `:extension-api` (ADR-0104).
include(":extension-api")
include(":extensions:git")
include(":extensions:ai")
// The repository's own detekt ruleset. A plain JVM module, not Android: a ruleset jar runs on the
// build host's JVM inside detekt's classpath, never on a device.
include(":detekt-rules")
