plugins {
    alias(libs.plugins.android.library)
}

// Offline ASR (Vosk, Apache-2.0) + system TTS. Vosk models are imported by
// the user as directories; nothing is downloaded automatically.

android {
    namespace = "com.stealthtranslate.speech"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:model"))
    // Official vosk-android-demo pattern: force AAR packaging (native .so).
    implementation("com.alphacephei:vosk-android:${libs.versions.vosk.get()}@aar")
    implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    implementation(libs.kotlinx.coroutines.android)
}
