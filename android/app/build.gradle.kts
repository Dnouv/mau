plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.mau.assistant"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }   // latest Compose needs 37.1+; runtime target stays 36
    }

    defaultConfig {
        applicationId = "dev.mau.assistant"
        minSdk = 30          // AccessibilityService.takeScreenshot + ACTION_IME_ENTER
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    // Release signing comes from the environment (CI secrets or your shell); without it, release falls back to the debug key.
    val releaseKeystore = System.getenv("MAU_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = releaseKeystore
            storePassword = System.getenv("MAU_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("MAU_KEY_ALIAS") ?: "mau"
            keyPassword = System.getenv("MAU_KEY_PASSWORD") ?: System.getenv("MAU_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        debug { buildConfigField("boolean", "DEMO", "false") }
        // Store-screenshot build: mock data, installs side-by-side (dev.mau.assistant.demo), never calls the API.
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "DEMO", "true")
            matchingFallbacks += listOf("debug")
        }
        release {
            buildConfigField("boolean", "DEMO", "false")
            isMinifyEnabled = false
            // Sideload-only for now (Play's Accessibility API policy bans autonomous agents).
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
}
