pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "9.4.1"
        id("org.jetbrains.kotlin.jvm") version "2.4.21"
        id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "NicoTrack"
include(":core")
// The app module needs the Android SDK. Set NICOTRACK_CORE_ONLY=1 to work on
// the shared model and its tests on a machine without it.
if (System.getenv("NICOTRACK_CORE_ONLY") == null) {
    include(":app")
    include(":wear")
}
