plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "dev.ysntrkc.focusflow.android"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "dev.ysntrkc.focusflow"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        // Another server for local work: ./gradlew :androidApp:installDebug -PapiOrigin=https://…
        val apiOrigin = providers.gradleProperty("apiOrigin").getOrElse("https://focusflow.ysntrkc.dev")
        buildConfigField("String", "API_ORIGIN", "\"$apiOrigin\"")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // The in-memory api of the screen tests.
    sourceSets.named("test") { kotlin.directories += "../ui/src/testSupport/kotlin" }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

dependencies {
    implementation(project(":ui"))
    implementation(libs.activity.compose)
    implementation(libs.core)
    implementation(libs.glance.appwidget)
    implementation(libs.work.runtime)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.room.runtime)
    testImplementation(libs.sqlite.framework)
}

tasks.withType<Test>().configureEach {
    // -Pscreenshots=<dir> also writes the widgets as PNG files.
    providers.gradleProperty("screenshots").orNull?.let {
        systemProperty("focusflow.screenshots", it)
        outputs.upToDateWhen { false }
    }
}
