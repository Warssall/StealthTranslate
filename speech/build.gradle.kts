plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Offline ASR (Vosk, Apache-2.0) + system TTS. Vosk models are imported by
// the user as directories; nothing is downloaded automatically.

android {
    namespace = "com.stealthtranslate.speech"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        jvmToolchain(17)
    }
}

dependencies {
    api(project(":core:model"))
    implementation(libs.vosk.android)
    implementation(libs.jna)
    implementation(libs.kotlinx.coroutines.android)
}
