plugins {
    alias(libs.plugins.ktlint)
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Applied from the root rather than per module: settings.gradle.kts discovers every
// apps/<id>/ui module by scanning the directory, so a new plugin is linted the moment
// it exists instead of when someone remembers to add the plugin to its build file.
subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    ktlint {
        // The codegen owns the formatting of these, and the CI drift gate regenerates
        // them from the backend schema -- ktlint reformatting them would fail that gate.
        filter { exclude { it.file.path.replace("\\", "/").contains("/generated/") } }
    }
}
