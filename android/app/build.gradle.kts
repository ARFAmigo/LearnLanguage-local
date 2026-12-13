plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Debug builds read the API token and server URL from server/.env so nothing has to be typed or committed.
val serverEnv: List<String> = rootProject.file("../server/.env").takeIf { it.exists() }?.readLines() ?: emptyList()
fun envValue(key: String): String? =
    serverEnv.firstOrNull { it.startsWith("$key=") }?.substringAfter("=")?.trim()?.takeIf { it.isNotEmpty() }
val defaultToken: String = envValue("API_TOKEN") ?: ""
// Tailscale serve URL; without it, fall back to USB development (`adb reverse tcp:8000 tcp:8000`).
val defaultServer: String = envValue("APP_SERVER_URL") ?: "http://127.0.0.1:8000"

android {
    namespace = "dev.learnlang.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.learnlang.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            buildConfigField("String", "DEFAULT_SERVER", "\"$defaultServer\"")
            buildConfigField("String", "DEFAULT_TOKEN", "\"$defaultToken\"")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("String", "DEFAULT_SERVER", "\"\"")
            buildConfigField("String", "DEFAULT_TOKEN", "\"\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
