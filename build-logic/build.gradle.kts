plugins {
    `kotlin-dsl`
}

repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    // Artifact deps needed so the precompiled script plugin can `apply(id = ...)` these
    // plugins at execution time. Versions come from gradle/libs.versions.toml (wired in via
    // settings.gradle.kts' versionCatalogs block), so this classpath can't silently drift
    // from the main build's catalog the way a hardcoded, comment-enforced version could.
    implementation("com.android.tools.build:gradle:${libs.versions.agp.get()}")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${libs.versions.kotlin.get()}")
    implementation("org.jetbrains.kotlin:kotlin-serialization:${libs.versions.kotlin.get()}")
}
