pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Tesseract4Android (cz.adaptech) is published on JitPack only.
        // Build-time repository: no runtime network use, Offline APK still
        // ships without the INTERNET permission.
        maven("https://jitpack.io")
    }
}

rootProject.name = "StealthTranslate"

// Core (framework-independent logic, unit-tested on the JVM)
include(":core:model")
include(":core:json")
include(":core:langdetect")
include(":core:domain")
include(":core:text")

// Android platform modules
include(":core:data")
include(":core:security")
include(":core:ui")

// Translation engines
include(":engine:bergamot")
include(":engine:llama")
include(":engine:remote")
include(":engine:router")

// On-device services
include(":ocr")
include(":speech")
include(":documents")
include(":modelmanager")

// UI features live as packages inside :app (app/screens/*) — they are
// Compose-only and share the Activity, so a separate Gradle module would
// only add build overhead without isolation benefits.

// Application
include(":app")
