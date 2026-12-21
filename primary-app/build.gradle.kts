import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

val enableAbiSplits = project.findProperty("enableAbiSplits")?.toString()?.toBoolean() == true
val enableVaultLockOverride = project.findProperty("enableVaultLock")?.toString()?.toBooleanStrictOrNull()
val usePlayDynamicAiRuntime = project.findProperty("usePlayDynamicAiRuntime")?.toString()?.toBoolean() == true

android {
    namespace = "com.personalai.primary"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.personalai.primary"
        minSdk = 29
        targetSdk = 36
        versionCode = 5
        versionName = "1.2.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (usePlayDynamicAiRuntime) {
        dynamicFeatures += setOf(":ai_runtime")
    } else {
        sourceSets {
            getByName("main") {
                kotlin.directories.add("../ai_runtime/src/main/kotlin")
                assets.directories.add("../ai_runtime/src/main/assets")
            }
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        create("release") {
            val storePath = keystoreProps.getProperty("storeFile") ?: System.getenv("SECONDMIND_STORE_FILE")
            if (!storePath.isNullOrBlank()) {
                storeFile = rootProject.file(storePath)
                storePassword = keystoreProps.getProperty("storePassword") ?: System.getenv("SECONDMIND_STORE_PASSWORD")
                keyAlias = keystoreProps.getProperty("keyAlias") ?: System.getenv("SECONDMIND_KEY_ALIAS")
                keyPassword = keystoreProps.getProperty("keyPassword") ?: System.getenv("SECONDMIND_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "ENABLE_VAULT_LOCK", (enableVaultLockOverride ?: false).toString())
            if (!enableAbiSplits) {
                ndk {
                    abiFilters += listOf("arm64-v8a")
                }
            }
        }
        release {
            buildConfigField("boolean", "ENABLE_VAULT_LOCK", (enableVaultLockOverride ?: false).toString())
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Keep arm64-v8a for mobile on-device LiteRT-LM, ONNX, and QNN/CPU runtimes.
            if (!enableAbiSplits) {
                ndk {
                    abiFilters += listOf("arm64-v8a")
                    debugSymbolLevel = "SYMBOL_TABLE"
                }
            } else {
                ndk {
                    debugSymbolLevel = "SYMBOL_TABLE"
                }
            }
            if (signingConfigs.getByName("release").storeFile?.exists() == true) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    bundle {
        abi {
            enableSplit = true
        }
        density {
            enableSplit = true
        }
        language {
            enableSplit = true
        }
    }

    // Optional standalone per-ABI APK splits when building with -PenableAbiSplits=true
    if (enableAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a")
                isUniversalApk = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            pickFirsts += listOf("lib/**/libc++_shared.so", "lib/**/libonnxruntime.so")
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/versions/9/previous-compilation-data.bin",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared-protocol"))
    implementation(project(":recorder-app"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite.ktx)
    implementation(libs.androidx.biometric)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commons.compress)
    implementation(libs.play.feature.delivery)
    implementation(libs.play.feature.delivery.ktx)
    if (!usePlayDynamicAiRuntime) {
        implementation(libs.litertlm.android)
        implementation(libs.onnxruntime.android)
        implementation(libs.whisper.android)
        implementation(fileTree(mapOf("dir" to "../ai_runtime/libs", "include" to listOf("*.aar"))))
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
