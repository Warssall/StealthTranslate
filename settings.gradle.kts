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

// Features
include(":features:translator")
include(":features:conversation")
include(":features:documents")
include(":features:library")
include(":features:settings")

// Application
include(":app")
