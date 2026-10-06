import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.kotlin.serialization)
    id("superin.compose-test")
}

val jdk = libs.versions.jdk.get()

android {
    namespace = "com.superin.platform.sdk"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(jdk)
        targetCompatibility = JavaVersion.toVersion(jdk)
    }
    testOptions {
        // Robolectric needs the merged resources for the stringResource() lookups a
        // composable under test performs -- ScreenChrome's strings are the first.
        unitTests { isIncludeAndroidResources = true }
    }
}

roborazzi {
    // Goldens are committed (spec §5) and recorded only by .github/workflows/roborazzi-record.yml on
    // Linux: Windows rasterises fonts differently, so a golden recorded here would fail CI's verify.
    outputDir.set(file("src/test/screenshots"))
    // A failed verify writes its diffs to build/, never beside the goldens; CI uploads this directory.
    compare { outputDir.set(layout.buildDirectory.dir("outputs/roborazzi")) }
    generateComposePreviewRobolectricTests {
        enable = true
        packages = listOf("com.superin.platform.sdk")
        includePrivatePreviews = true
        // The generated @Config hard-codes sdk 33; robolectric.properties' sdk=36 does not override it,
        // and only the 36 android-all jar is staged offline.
        robolectricConfig.put("sdk", "[36]")
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.fromTarget(jdk) }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.material3)
    api(libs.navigation.compose)
    api(libs.kotlinx.serialization.json)
    api(libs.ktor.client.core)
    // api, not implementation: AppEntry.titleRes carries @get:StringRes, so the
    // annotation is part of this module's public surface.
    api(libs.androidx.annotation)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.auth)
    // BackHandler, for SuperinEditorSheet. Already on the classpath through
    // navigation-compose; declared because this module now calls it directly.
    implementation(libs.activity.compose)
    // The @Preview annotation for the SDK's own composable previews (SuperinSkeleton),
    // matching what superin.plugin-ui gives every plugin ui module.
    implementation(libs.compose.ui.tooling.preview)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.previewscanner)
    testImplementation(libs.composable.preview.scanner)
}
