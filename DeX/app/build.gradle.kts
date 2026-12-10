plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

android {
    namespace = "com.dexstudios.dex"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.dexstudios.dex"
        minSdk = 33
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"

        // Google Sign-In server (OAuth "Web application") client ID used as the
        // Credential Manager serverClientId / ID-token audience. The Android OAuth
        // client is matched automatically via package + SHA-1 — do NOT put the
        // Android client ID here. Configure via -PGOOGLE_SIGN_IN_CLIENT_ID="..."
        // or gradle.properties; blank = sign-in hidden.
        val googleClientId = providers.gradleProperty("GOOGLE_SIGN_IN_CLIENT_ID").orNull ?: ""
        buildConfigField("String", "GOOGLE_SIGN_IN_CLIENT_ID", "\"$googleClientId\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    packaging {
        jniLibs {
            // Keep libdex_quic.so uncompressed and 16 KB zip-aligned for Android 15+/Google Play.
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
            excludes += "META-INF/LICENSE.md"
            excludes += "META-INF/LICENSE.txt"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/NOTICE.txt"
        }
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        freeCompilerArgs.addAll(
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:reportsDestination=" +
                layout.buildDirectory.get().asFile.absolutePath + "/compose_metrics",
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:stabilityConfigurationPath=" +
                rootProject.file("compose_stability.conf").absolutePath
        )
    }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.koin.androidx.compose)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)

  // Liquid Glass Backdrop
  implementation(libs.backdrop)

  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.mockk)
  testImplementation(libs.ktor.client.mock)
  testImplementation(libs.json.org)

  // Serialization, Shared Wire Protocol, Shared Data & Domain (Plan 030)
  implementation(project(":core:protocol"))
  implementation(project(":core:data"))
  implementation(project(":core:domain"))
  implementation(project(":core:network"))
  // Shared Design System — the same component library the desktop app renders. Until this line
  // existed `app/src/main/java/.../ui` carried a hand-copied fork of these composables and the
  // two copies drifted; the fork is now being deleted in favour of this dependency.
  implementation(project(":core:designsystem"))
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.ktor.serialization.kotlinx.json)

  // OkHttp (WebSocket client & HTTP pull/relay)
  implementation(libs.okhttp)

  // HTTP/3 (QUIC) is provided natively by unified Rust `dex_quic` (`jniLibs/<abi>/libdex_quic.so`)
  // built with Android NDK r28 (16 KB ELF page-aligned) via `scripts/build-android-quic.sh`.

    // Storage
    implementation(libs.androidx.datastore.preferences)

    // Logging
    implementation(libs.timber)

  // Ktor Client
  implementation(libs.ktor.client.core)
  implementation(libs.ktor.client.cio)
  implementation(libs.ktor.client.content.negotiation)

  // WorkManager
  implementation(libs.androidx.work.runtime.ktx)

  // Koin
  implementation(libs.koin.android)

  // QR Scanner
  implementation(libs.play.services.code.scanner)

  // Image & Video Thumbnail Loading
  implementation(libs.coil.compose)
  implementation(libs.coil.video)
  implementation(libs.coil.network.okhttp)

  // Baseline Profiles (AOT compilation for cold-start perf)
  implementation(libs.androidx.profileinstaller)

  // Credential Manager
  implementation(libs.androidx.identity.core)
  implementation(libs.androidx.identity.play)
  implementation(libs.androidx.identity.googleid)

  // AppFunctions
  implementation(libs.androidx.appfunctions)
  ksp(libs.androidx.appfunctions.compiler)
}
