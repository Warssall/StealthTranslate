plugins {
    alias(libs.plugins.android.library)
}

// Bergamot/Marian NMT engine.
//
// Native sources are NOT vendored: scripts/prepare-native.sh clones
// mozilla/translations at a pinned commit (+ submodules) and pcre2 into
// ../../third_party and applies the patches in src/main/cpp/patches.
// The CMake entry point below mirrors the recipe proven by the
// Ngoroth/offline-translator-android project (Apache-2.0).

val thirdPartyDir = rootProject.layout.projectDirectory.dir("third_party").asFile
val mozillaSource = thirdPartyDir.resolve("mozilla-translations")
val pcreSource = thirdPartyDir.resolve("pcre2")

android {
    namespace = "com.stealthtranslate.engine.bergamot"
    compileSdk = 37
    compileSdkMinor = 2
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                // Only the JNI library: the upstream tree also defines CLI and
                // test targets that must never ship in the APK.
                targets += "bergamot_jni"
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DMOZILLA_SOURCE=${mozillaSource.absolutePath}",
                    "-DMOZILLA_PCRE_SOURCE=${pcreSource.absolutePath}",
                    "-DCMAKE_POLICY_VERSION_MINIMUM=3.5",
                    "-DCMAKE_DISABLE_FIND_PACKAGE_BLAS=ON",
                    "-DCMAKE_DISABLE_FIND_PACKAGE_LAPACK=ON",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

// Fail configuration early with an actionable message when native sources are absent.
val checkNativeSources = tasks.register("checkBergamotSources") {
    inputs.files(fileTree("src/main/cpp"))
    outputs.file(layout.buildDirectory.file("bergamot-sources-present.txt"))
    doLast {
        val inference = mozillaSource.resolve("inference/CMakeLists.txt")
        val pcre = pcreSource.resolve("CMakeLists.txt")
        if (!inference.isFile || !pcre.isFile) {
            throw GradleException(
                "Bergamot native sources are missing. Run scripts/prepare-native.sh first " +
                    "(clones mozilla/translations@8eada038 and pcre2-10.49 into third_party/).",
            )
        }
        outputs.files.singleFile.writeText("ok\n")
    }
}
tasks.named("preBuild").configure { dependsOn(checkNativeSources) }

dependencies {
    api(project(":core:model"))
    api(project(":core:domain"))
    implementation(libs.kotlinx.coroutines.android)
}
