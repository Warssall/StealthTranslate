plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// Two editions sharing max code:
//  - offline: NO android.permission.INTERNET at all (manifest has none)
//  - hybrid:  INTERNET declared only in src/hybrid/AndroidManifest.xml

android {
    namespace = "com.stealthtranslate"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.stealthtranslate"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("offline") {
            dimension = "edition"
            applicationIdSuffix = ".offline"
            versionNameSuffix = "-offline"
        }
        create("hybrid") {
            dimension = "edition"
            applicationIdSuffix = ".hybrid"
            versionNameSuffix = "-hybrid"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        jvmToolchain(17)
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }

    sourceSets {
        getByName("main") {
            // Model catalog generated into modelmanager resources.
            assets.srcDir("${rootProject.projectDir}/modelmanager/src/main/resources")
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:json"))
    implementation(project(":core:langdetect"))
    implementation(project(":core:domain"))
    implementation(project(":core:text"))
    implementation(project(":core:data"))
    implementation(project(":core:security"))
    implementation(project(":core:ui"))
    implementation(project(":engine:bergamot"))
    implementation(project(":engine:llama"))
    implementation(project(":engine:remote"))
    implementation(project(":engine:router"))
    implementation(project(":ocr"))
    implementation(project(":speech"))
    implementation(project(":documents"))
    implementation(project(":modelmanager"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.appcompat)
}
