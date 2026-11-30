plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

val includeX86 = (findProperty("abiIncludeX86_64") as String? ?: "false").toBoolean()
val dotprod = (findProperty("llamaDotprod") as String? ?: "false").toBoolean()

android {
    namespace = "dev.ollamobile.core.engine"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        ndk {
            abiFilters += if (includeX86) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=OFF",
                    // llama.cpp options — see docs/DECISIONS.md §11
                    "-DLLAMA_NATIVE=OFF",
                    "-DLLAMA_BUILD_COMMON=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DGGML_ACCELERATE=OFF",
                    "-DGGML_BLAS=OFF",
                    "-DGGML_CUDA=OFF",
                    "-DGGML_HIP=OFF",
                    "-DGGML_METAL=OFF",
                    "-DGGML_OPENCL=OFF",
                    "-DGGML_KOMPUTE=OFF",
                    "-DGGML_VULKAN=OFF",
                )
                // Opt-in: ARMv8.2-a dotprod kernels (requires compatible CPU on every target device).
                if (dotprod) {
                    arguments += "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod"
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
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

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
