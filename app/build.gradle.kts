import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val jdk = libs.versions.jdk.get()

android {
    namespace = "com.superin.app"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        applicationId = "com.superin.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"

        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            "\"${localProps.getProperty("SUPERIN_GOOGLE_WEB_CLIENT_ID", "")}\"",
        )
    }
    buildFeatures { buildConfig = true }
    androidResources {
        // AGP generates res/xml/_generated_res_locale_config.xml from the
        // locales actually present in resources and points
        // android:localeConfig at it, so the system language picker lists
        // exactly what the app ships. Requires res/resources.properties.
        generateLocaleConfig = true
    }
    lint {
        abortOnError = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(jdk)
        targetCompatibility = JavaVersion.toVersion(jdk)
    }
    testOptions {
        // Compose UI tests run on the JVM under Robolectric, so they live in the
        // ordinary `test` source set and inside the same `./gradlew test` gate as
        // everything else. Robolectric needs the merged resources for the
        // stringResource() lookups a composable under test performs.
        unitTests { isIncludeAndroidResources = true }
    }
    buildTypes {
        debug {
            // Emulator loopback; paired with the cleartext permission in
            // src/debug/AndroidManifest.xml so neither reaches release.
            //
            // Overridable because 10.0.2.2 is not always reachable: it routes through
            // the host's network stack, so a host firewall that does not know the
            // server's interpreter blocks it while the emulator itself is fine. The
            // way out needs no admin -- `adb reverse tcp:8000 tcp:8000` tunnels over
            // the adb channel instead -- but the app must then ask for 127.0.0.1:
            //
            //   ./gradlew :app:installDebug -PserverBaseUrl=http://127.0.0.1:8000
            //   adb reverse tcp:8000 tcp:8000
            //
            // Same escape hatch serves a real device pointed at a LAN address.
            val debugBaseUrl = (findProperty("serverBaseUrl") as String?) ?: "http://10.0.2.2:8000"
            buildConfigField("String", "SERVER_BASE_URL", "\"$debugBaseUrl\"")
        }
        release {
            buildConfigField("String", "SERVER_BASE_URL", "\"https://api.superin.app\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.fromTarget(jdk) }
}

// The Android runtime Robolectric executes against, resolved by Gradle and staged
// here rather than downloaded by Robolectric at test time, which would make the test
// task hit the network and depend on ambient ~/.m2 state.
//
// A known upstream limitation this does NOT solve: Robolectric's native-runtime
// loader builds a path from a URL and then uses it as a filesystem path, so any space
// in the absolute path -- wherever the jar is staged -- arrives percent-encoded
// (`C:\Users\Tuan%20Linh\...`) and the load fails. Unfixed in 4.16.1, and 4.17-beta-4
// is worse (both tests fail rather than one). CI checks out under a space-free path,
// so this only bites a working copy whose own path contains a space.
val robolectricRuntime = configurations.create("robolectricRuntime")

val copyRobolectricRuntime = tasks.register<Copy>("copyRobolectricRuntime") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}

tasks.withType<Test>().configureEach {
    // inputs.dir, not dependsOn: dependsOn orders the two tasks but leaves the runtime
    // out of the test task's fingerprint, so bumping the android-all version would
    // re-run the copy and then report the tests UP-TO-DATE against the old jar. The
    // Provider carries the task dependency, so the ordering comes along for free.
    val runtime = copyRobolectricRuntime.map { it.destinationDir }
    inputs.dir(runtime).withPropertyName("robolectricRuntime")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", runtime.get().absolutePath)
}

dependencies {
    implementation(project(":platform-sdk"))
    // Auto-depend mọi plugin ui module
    rootDir.resolve("apps").listFiles()?.sortedBy { it.name }?.forEach { dir ->
        if (dir.resolve("ui/build.gradle.kts").exists()) {
            add("implementation", project(":apps-${dir.name}-ui"))
        }
    }
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.json)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    robolectricRuntime(libs.robolectric.android.all)
}
