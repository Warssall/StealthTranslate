plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
}

// Design system: light/dark/AMOLED themes, Material You dynamic color,
// shared components. No business logic here.

android {
    namespace = "com.stealthtranslate.core.ui"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // androidx.core (WindowCompat) — not pulled transitively by compose.
    implementation(libs.androidx.core.ktx)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.extended)
    api(libs.androidx.compose.ui.tooling.preview)
    api(libs.androidx.lifecycle.runtime.compose)
    api(libs.kotlinx.coroutines.android)
    implementation(project(":core:model"))
    debugImplementation(libs.androidx.compose.ui.tooling)
}
