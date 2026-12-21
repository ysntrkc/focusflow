plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    jvmToolchain(21)

    android {
        namespace = "dev.ysntrkc.focusflow.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Runs the common tests on the Android target too, so Android-only API gaps show up in CI.
        withHostTest {}
    }

    // The JVM target exists only so the shared tests run without an Android SDK or emulator.
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

val openApiFile = rootProject.layout.projectDirectory.file("../docs/openapi.json")
val generatedDir = layout.projectDirectory.dir("src/commonMain/kotlin/dev/ysntrkc/focusflow/api/generated")
val contractDir = rootProject.layout.projectDirectory.dir("../contract/timer")

val generateApiModels = tasks.register("generateApiModels") {
    group = "build"
    description = "Regenerates the API models from docs/openapi.json."
    val input = openApiFile
    val output = generatedDir
    inputs.file(input)
    outputs.dir(output)
    doLast {
        val dir = output.asFile
        dir.mkdirs()
        ApiModelGenerator.generate(input.asFile).forEach { (name, content) ->
            dir.resolve(name).writeText(content)
        }
    }
}

val checkApiModels = tasks.register("checkApiModels") {
    group = "verification"
    description = "Fails when the committed API models differ from docs/openapi.json."
    val input = openApiFile
    val committed = generatedDir
    inputs.file(input)
    inputs.dir(committed)
    doLast {
        val stale = ApiModelGenerator.generate(input.asFile).filter { (name, content) ->
            val file = committed.asFile.resolve(name)
            !file.exists() || file.readText() != content
        }.keys
        check(stale.isEmpty()) {
            "API models are out of date with docs/openapi.json ($stale). Run ./gradlew :shared:generateApiModels."
        }
    }
}

tasks.named("check") { dependsOn(checkApiModels) }

tasks.named<Test>("jvmTest") {
    inputs.dir(contractDir).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("focusflow.contractDir", contractDir.asFile.absolutePath)
}
