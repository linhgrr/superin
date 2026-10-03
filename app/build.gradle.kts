import org.gradle.api.tasks.PathSensitivity
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("superin.compose-test")
    alias(libs.plugins.google.services)
}

val jdk = libs.versions.jdk.get()

android {
    namespace = "com.superin.app"
    compileSdk = libs.versions.compileSdk.get().toInt()

    // Read once here so both defaultConfig (web client id) and the release
    // signingConfig (upload key) can pull from it; an absent file is tolerated.
    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }

    defaultConfig {
        applicationId = "com.superin.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // Overridable so CI can stamp a monotonic build number (git commit
        // count) and a release name from the tag; local builds keep 1 / 0.1.0.
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("versionName") as String?) ?: "0.1.0"

        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            // Public (it ships in the APK and is already in google-services.json), so the
            // real id is the default; local.properties can still override it per-machine.
            "\"${localProps.getProperty(
                "SUPERIN_GOOGLE_WEB_CLIENT_ID",
                "497645582952-2aes0ula9j1450h1g3nj71ouofu98ja2.apps.googleusercontent.com",
            )}\"",
        )
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        // Exception: this module also declares an `androidTest` source set below, for
        // the handful of tests that need a real device -- an emulator gesture, not a
        // Robolectric one.
        unitTests { isIncludeAndroidResources = true }
    }
    signingConfigs {
        // Upload key for Play App Signing. Path + passwords come from
        // local.properties (gitignored); a checkout without them simply can't
        // sign a release, which only matters for the release build itself.
        create("release") {
            val ksPath = localProps.getProperty("SUPERIN_UPLOAD_KEYSTORE_FILE")
            if (ksPath != null) {
                storeFile = rootProject.file(ksPath)
                storePassword = localProps.getProperty("SUPERIN_UPLOAD_KEYSTORE_PASSWORD")
                keyAlias = localProps.getProperty("SUPERIN_UPLOAD_KEY_ALIAS")
                keyPassword = localProps.getProperty("SUPERIN_UPLOAD_KEY_PASSWORD")
            }
        }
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
            buildConfigField("String", "SERVER_BASE_URL", "\"https://superin-api.rinkuzu.app\"")
            if (localProps.getProperty("SUPERIN_UPLOAD_KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    sourceSets {
        // One copy of TestPlatformHttp.kt, compiled into both test source sets.
        // Kotlin `internal` is per-compilation and androidTest is not a friend of
        // test, so a shared directory is the only way the instrumented suite reaches
        // platformHttp() without a second copy of it drifting from the first.
        getByName("test") { kotlin.srcDir("src/sharedTest/kotlin") }
        getByName("androidTest") { kotlin.srcDir("src/sharedTest/kotlin") }
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.fromTarget(jdk) }
}

// The plugin ui modules this APK bundles. One list, read twice: once to depend on
// them and once to tell AppEntryConformanceTest what it should find, so the test
// cannot drift from the build.
val bundledAppIds: List<String> = rootDir.resolve("apps").listFiles()
    ?.filter { it.resolve("ui/build.gradle.kts").exists() }
    ?.map { it.name }
    ?.sorted()
    .orEmpty()

tasks.withType<Test>().configureEach {
    systemProperty("superin.bundledAppIds", bundledAppIds.joinToString(","))
    // AppEntryConformanceTest reads each bundled plugin's tools.py to check every tool
    // has a user-facing label; the test's working directory is app/, not the repo root.
    systemProperty("superin.repoRoot", rootDir.absolutePath)
    // Declared so a backend-only tools.py change reruns the test instead of leaving it UP-TO-DATE.
    inputs.files(fileTree(rootDir.resolve("apps")) { include("*/service/tools.py") })
        .withPropertyName("pluginTools")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(project(":platform-sdk"))
    // Auto-depend mọi plugin ui module
    bundledAppIds.forEach { id -> add("implementation", project(":apps-$id-ui")) }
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
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.billing)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.json)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.ktor.client.content.negotiation)
    androidTestImplementation(libs.ktor.serialization.json)
    // Forces espresso-core above the 3.5.0 compose-ui-test-junit4 pulls in transitively --
    // see the version catalog comment for why that one crashes touch injection on this
    // device's API level.
    androidTestImplementation(libs.androidx.test.espresso.core)
    // defaultConfig.testInstrumentationRunner above names this class as a string, so
    // nothing else in this file would fail to compile if it disappeared -- declared
    // explicitly rather than left to arrive as a side effect of the espresso pin.
    androidTestImplementation(libs.androidx.test.runner)
    // Supplies AndroidJUnit4, which every @RunWith in this source set depends on --
    // same reasoning as the runner above, pinned rather than left transitive.
    androidTestImplementation(libs.androidx.test.ext.junit)
}
