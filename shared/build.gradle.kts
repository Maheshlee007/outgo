plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val onMac = org.jetbrains.kotlin.konan.target.HostManager.hostIsMac

kotlin {
    jvmToolchain(21)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi", "androidx.compose.material3.ExperimentalMaterial3Api")
    }
    android {
        namespace = "app.outgo.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        androidResources { enable = true }
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    jvm() // no desktop app: it runs the tests and draws the screenshots in CI
    if (onMac) {
        listOf(iosArm64(), iosSimulatorArm64()).forEach { it.binaries.framework { baseName = "Shared"; isStatic = true } }
    }
    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.resources)
            implementation(libs.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
            api(libs.room.runtime)
            implementation(libs.haze)
            implementation(libs.haze.blur)
            implementation(project(":parser-core"))
        }
        // One bridge to the bank parsers, compiled per platform because they use java.math.
        androidMain { kotlin.srcDir("src/bankBridge/kotlin"); kotlin.srcDir("src/jvmBridge/kotlin"); dependencies { implementation(libs.sqlite.framework) } }
        jvmMain { kotlin.srcDir("src/bankBridge/kotlin"); kotlin.srcDir("src/jvmBridge/kotlin"); dependencies { implementation(libs.sqlite.bundled) } }
        if (onMac) iosMain { kotlin.srcDir("src/bankBridge/kotlin"); dependencies { implementation(libs.sqlite.bundled) } }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.coroutines.swing)
            implementation(compose.desktop.linux_x64)
        }
    }
}

compose.resources { packageOfResClass = "app.outgo.res" }

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
    if (onMac) {
        add("kspIosArm64", libs.room.compiler)
        add("kspIosSimulatorArm64", libs.room.compiler)
    }
}
