// Bank message parsers from PennyWise (AGPL-3.0, see NOTICE.md). Sources are unmodified.
plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    jvmToolchain(21)
    jvm()
    if (org.jetbrains.kotlin.konan.target.HostManager.hostIsMac) {
        iosArm64()
        iosSimulatorArm64()
    }
    sourceSets {
        commonMain.dependencies { api(libs.kotlinx.datetime) }
        // The parsers import java.math/java.text/java.util; src/iosMain stands in for them on iPhone.
        getByName("jvmMain").kotlin.srcDir("src/main/kotlin")
        if (org.jetbrains.kotlin.konan.target.HostManager.hostIsMac) iosMain { kotlin.srcDir("src/main/kotlin") }
        getByName("jvmTest") {
            kotlin.srcDir("src/test/kotlin")
            resources.srcDir("src/test/resources")
            dependencies {
                implementation(libs.junit.jupiter)
                runtimeOnly("org.junit.platform:junit-platform-launcher")
            }
        }
    }
}
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = maxOf(1, Runtime.getRuntime().availableProcessors() / 2)
}
