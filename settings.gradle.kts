pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "superin"

include(":app")
include(":platform-sdk")
project(":platform-sdk").projectDir = file("platform/android/sdk")

// Auto-include mọi plugin ui: apps/<id>/ui có build.gradle.kts → module :apps-<id>-ui
file("apps").listFiles()?.sortedBy { it.name }?.forEach { dir ->
    val uiBuild = File(dir, "ui/build.gradle.kts")
    if (uiBuild.exists()) {
        val name = ":apps-${dir.name}-ui"
        include(name)
        project(name).projectDir = File(dir, "ui")
    }
}
