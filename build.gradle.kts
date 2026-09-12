plugins {
    alias(libs.plugins.ktlint)
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.google.services) apply false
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

// Robolectric downloads its android-all jar on first use unless told otherwise, which
// would make the test gate depend on the network. Staged from a resolved configuration
// instead, and pointed at with robolectric.offline in `superin.compose-test`.
//
// One task for the whole build, here, rather than one per consuming module. The jar is
// 204 MB, so a per-module copy costs that again for every plugin ui module -- but a
// shared *directory* alone is not enough either: N modules each registering their own
// copy into it is N tasks in N projects claiming one output path, which Gradle rejects
// as an implicit dependency the moment two of their Test tasks run in one invocation.
// One producer, N consumers.
val robolectricRuntime = configurations.create("robolectricRuntime")

dependencies {
    add(robolectricRuntime.name, libs.robolectric.android.all)
}

tasks.register<Copy>("stageRobolectricRuntime") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}
