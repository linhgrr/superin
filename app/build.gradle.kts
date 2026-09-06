import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.superin.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.superin.app"
        minSdk = 26
        targetSdk = 35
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        debug {
            // Emulator loopback; paired with the cleartext permission in
            // src/debug/AndroidManifest.xml so neither reaches release.
            buildConfigField("String", "SERVER_BASE_URL", "\"http://10.0.2.2:8000\"")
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
}
