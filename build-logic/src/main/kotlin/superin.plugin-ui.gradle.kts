import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

// Convention plugin for an apps/<id>/ui module. Carries everything that is
// genuinely common across plugin ui modules so a plugin's own build.gradle.kts
// only needs `plugins { id("superin.plugin-ui") }` plus its `namespace` and any
// dependency unique to that plugin.
//
// Note: the `libs` version-catalog accessor generated for the main build's
// scripts is NOT available here — this file is compiled as part of the
// `build-logic` included build, not the main build. We reach the catalog
// explicitly instead.
val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun version(name: String) = libs.findVersion(name).get().requiredVersion
val jdk = version("jdk")

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("superin.compose-test")
}

android {
    compileSdk = version("compileSdk").toInt()
    defaultConfig { minSdk = version("minSdk").toInt() }
    // Module path is apps/<id>/ui, so the plugin's id is the parent directory.
    // Derived rather than declared: a plugin author cannot forget it, and it
    // cannot disagree with the module's location.
    resourcePrefix = "${project.projectDir.parentFile.name}_"
    lint {
        abortOnError = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(jdk)
        targetCompatibility = JavaVersion.toVersion(jdk)
    }
    testOptions {
        // Robolectric needs the merged resources for the stringResource() lookups a
        // composable under test performs -- TodoScreen's strings are the first.
        unitTests { isIncludeAndroidResources = true }
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.fromTarget(jdk) }
}

dependencies {
    add("implementation", project(":platform-sdk"))
    add("implementation", libs.findLibrary("lifecycle-viewmodel-compose").get())
    add("implementation", libs.findLibrary("lifecycle-runtime-compose").get())
    add("implementation", libs.findLibrary("compose-ui-tooling-preview").get())
    add("testImplementation", libs.findLibrary("junit").get())
    add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
    add("testImplementation", libs.findLibrary("ktor-client-mock").get())
    add("testImplementation", libs.findLibrary("ktor-client-content-negotiation").get())
    add("testImplementation", libs.findLibrary("ktor-serialization-json").get())
}
