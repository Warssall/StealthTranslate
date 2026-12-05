plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Local LLM engine on llama.cpp (git submodule at third_party/llama.cpp,
// pinned tag v1.1.1). Pattern follows the official examples/llama.android
// module from ggml-org/llama.cpp (MIT).

val llamaDir = rootProject.layout.projectDirectory.dir("third_party/llama.cpp").asFile

android {
    namespace = "com.stealthtranslate.engine.llama"
    compileSdk = 36
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DLLAMA_BUILD_COMMON=ON",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_OPENSSL=OFF",
                    "-DBUILD_SHARED_LIBS=OFF",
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
    kotlin {
        jvmToolchain(17)
    }
}

val checkLlamaSources = tasks.register("checkLlamaSources") {
    inputs.dir("src/main/cpp")
    outputs.file(layout.buildDirectory.file("llama-sources-present.txt"))
    doLast {
        if (!llamaDir.resolve("CMakeLists.txt").isFile) {
            throw GradleException(
                "llama.cpp submodule is missing. Run scripts/prepare-native.sh " +
                    "(git submodule update --init third_party/llama.cpp).",
            )
        }
        outputs.files.singleFile.writeText("ok\n")
    }
}
tasks.named("preBuild").configure { dependsOn(checkLlamaSources) }

dependencies {
    api(project(":core:model"))
    api(project(":core:domain"))
    implementation(libs.kotlinx.coroutines.android)
}
