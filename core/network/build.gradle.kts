plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.multiplatform.library)
}

kotlin {

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    android {
        namespace = "com.dexstudios.dex.core.network"
        compileSdk = 36
        minSdk = 26
        withHostTest {}
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kermit)
            implementation(libs.androidx.datastore.preferences)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.coroutines)
            api(project(":core:protocol"))
            implementation(project(":core:data"))
            implementation(project(":core:domain"))
            implementation(project(":core:sync"))
        }

        getByName("desktopMain").dependencies {
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.core)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.netty)
            implementation(libs.ktor.server.websockets)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.jmdns)
        }

        val jvmTest = getByName("desktopTest") {
            dependencies {
                implementation(libs.mockk)
                implementation(libs.ktor.server.test.host)
                // The WAN relay orchestration contract tests run against the REAL
                // server module's relay routes (same wire law both sides of deployment).
                // Guarded with findProject (older settings builds may omit :server), but
                // depended on by STRING — passing the Project object itself is a
                // deprecated dependency notation slated for removal in Gradle 10.
                if (findProject(":server") != null) {
                    implementation(project(":server"))
                }
            }
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

// :core:network:desktopTest exercises the real :server relay routes (WanRelayClientTest),
// and :server targets JDK 25 (FFM API for fast-anything Rust ports). Scope JDK 25 strictly
// to desktopTest so commonMain / desktopMain / androidMain remain JVM 17 compatible.
configurations.matching {
    it.name in setOf("desktopTestCompileClasspath", "desktopTestRuntimeClasspath")
}.configureEach {
    attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
}

tasks.named<Test>("desktopTest") {
    val toolchains = project.extensions.getByType(org.gradle.jvm.toolchain.JavaToolchainService::class.java)
    javaLauncher.set(
        toolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
        },
    )
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
