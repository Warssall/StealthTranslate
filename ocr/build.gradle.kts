plugins {
    alias(libs.plugins.android.library)
}

// Camera OCR via Tesseract4Android (Apache-2.0 wrapper around libtesseract).
// tessdata files are imported by the user (tessdata_fast), never downloaded
// automatically.

android {
    namespace = "com.stealthtranslate.ocr"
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
    implementation(libs.tesseract4android)
    implementation(libs.kotlinx.coroutines.android)
}
