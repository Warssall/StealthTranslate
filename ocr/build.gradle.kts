plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Camera OCR via Tesseract4Android (Apache-2.0 wrapper around libtesseract).
// tessdata files are imported by the user (tessdata_fast), never downloaded
// automatically.

android {
    namespace = "com.stealthtranslate.ocr"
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
    implementation(libs.tesseract4android)
    implementation(libs.kotlinx.coroutines.android)
}
