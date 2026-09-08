import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

// Compose UI tests run on the JVM under Robolectric, so they live in the ordinary
// `test` source set and inside the same `./gradlew test` gate as everything else.
// Three modules need this identically -- :app, :platform-sdk, and every
// apps/<id>/ui -- and the offline wiring below needed a comment to explain itself,
// so it lives here once rather than in three copies that can drift apart.
// Exception: :app also has an `androidTest` source set (see app/build.gradle.kts) for
// the handful of tests that need a real device -- an emulator gesture, not a Robolectric
// one. Its wiring is declared in app/build.gradle.kts itself, not here, since it is not
// shared by the other two modules.
//
// Apply AFTER an AGP plugin: this script configures dependencies and Test tasks and
// deliberately does not touch the `android {}` block. `isIncludeAndroidResources`
// stays in each module's own build file, because reaching it from here means casting
// to a CommonExtension across both the application and library plugins for the sake
// of one line.
val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun library(name: String) = libs.findLibrary(name).get()

dependencies {
    add("testImplementation", library("robolectric"))
    add("testImplementation", platform(library("compose-bom")))
    add("testImplementation", library("compose-ui-test-junit4"))
    // debugImplementation, not testImplementation: -manifest supplies the empty
    // Activity that createComposeRule hosts a composable in, and Robolectric reads
    // it from the merged debug manifest rather than from the test classpath.
    add("debugImplementation", library("compose-ui-test-manifest"))
}

// The producer is `:stageRobolectricRuntime` in the root build script -- one task for
// the whole build, because the jar is large and because Gradle rejects N tasks in N
// projects all claiming the same output directory. See the comment there.
//
// Note for a working copy whose own path contains a space: Robolectric 4.16.1
// percent-encodes the directory it is given (`C:\Users\Tuan%20Linh\...`) and the load
// fails. Unfixed in 4.16.1, and 4.17-beta-4 is worse. CI checks out under a
// space-free path, so this only bites locally.
val runtimeDir = rootProject.layout.buildDirectory.dir("robolectric-runtime")

tasks.withType<Test>().configureEach {
    dependsOn(":stageRobolectricRuntime")
    // inputs.dir as well as the dependency: dependsOn orders the two tasks but leaves
    // the runtime out of the test task's fingerprint, so bumping the android-all
    // version would re-stage the jar and then report the tests UP-TO-DATE against the
    // old one.
    inputs.dir(runtimeDir).withPropertyName("robolectricRuntime")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", runtimeDir.get().asFile.absolutePath)
}
