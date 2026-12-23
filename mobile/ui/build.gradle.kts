plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "dev.ysntrkc.focusflow.ui"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Packs composeResources (the font files) into the app.
        androidResources { enable = true }
    }

    // As in shared, the JVM target exists only for tests: the screens render without an emulator.
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":shared"))
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.compose.ui)
            implementation(libs.compose.resources)
            implementation(libs.navigation.compose)
        }
        jvmTest.get().kotlin.srcDir("src/testSupport/kotlin")
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            implementation(compose.desktop.currentOs)
            implementation(libs.ktor.client.mock)
            implementation(libs.room.runtime)
        }
    }
}

compose.resources {
    packageOfResClass = "dev.ysntrkc.focusflow.ui.resources"
}

tasks.named<Test>("jvmTest") {
    // Screens are drawn offscreen; -Pscreenshots=<dir> also writes them as PNG files.
    systemProperty("java.awt.headless", "true")
    providers.gradleProperty("screenshots").orNull?.let {
        systemProperty("focusflow.screenshots", it)
        outputs.upToDateWhen { false }
    }
}
