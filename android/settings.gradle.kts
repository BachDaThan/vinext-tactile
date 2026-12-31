pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "vinext-tactile-android"
include(":app")
// Archived companion: never required by Core or its normal build/test/release.
if (providers.gradleProperty("includeLegacyPlugin").orNull == "true") include(":plugin")
