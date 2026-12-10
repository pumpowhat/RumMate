import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseBaseUrl = providers.gradleProperty("rummateApiBaseUrl").orNull?.let { value ->
    val url = URI(value)
    require(
        url.scheme == "https" && url.host != null && url.rawUserInfo == null &&
            url.rawQuery == null && url.rawFragment == null && url.rawPath.endsWith("/"),
    ) {
        "rummateApiBaseUrl must be an HTTPS base URL ending in /"
    }
    url.toASCIIString()
}.orEmpty()

// Debug API base URL. The default reaches the host machine from the emulator. On a real phone
// (USB or wireless debugging), run `adb reverse tcp:3000 tcp:3000` and build with
// -PrummateDebugApiBaseUrl=http://localhost:3000/api/v1/ (or set it in ~/.gradle/gradle.properties).
// Cleartext HTTP is only allowed to 10.0.2.2 and localhost; use HTTPS for any other host.
val debugBaseUrl = providers.gradleProperty("rummateDebugApiBaseUrl").orNull?.let { value ->
    val url = URI(value)
    require(
        (url.scheme == "http" || url.scheme == "https") && url.host != null &&
            url.rawQuery == null && url.rawFragment == null && url.rawPath.endsWith("/"),
    ) {
        "rummateDebugApiBaseUrl must be an HTTP(S) base URL ending in /"
    }
    url.toASCIIString()
} ?: "http://10.0.2.2:3000/api/v1/"

val googleWebClientId = providers.gradleProperty("rummateGoogleWebClientId").orNull.orEmpty()
require(googleWebClientId.isEmpty() || googleWebClientId.matches(Regex("[a-zA-Z0-9_-]+\\.apps\\.googleusercontent\\.com"))) {
    "rummateGoogleWebClientId must be a Google OAuth Web client ID."
}

android {
    namespace = "com.group6.roommate"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.group6.roommate"
        minSdk = 27
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    }

    buildTypes {
        debug {
            buildConfigField("String", "BASE_URL", "\"$debugBaseUrl\"")
        }
        release {
            buildConfigField("String", "BASE_URL", "\"$releaseBaseUrl\"")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.credentials.core)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.google.id)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.coil.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.socket.io) { exclude(group = "org.json", module = "json") }
    ksp(libs.hilt.compiler)
    ksp(libs.androidx.room.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
