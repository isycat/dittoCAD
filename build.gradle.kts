import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

/** Every module's headless tests: no graphics card, no window, fast enough to run on each change. */
val unitTests by tasks.registering {
    group = "verification"
    description = "Runs every module's unit tests."
}

/** ktlint and detekt across the build. */
val lint by tasks.registering {
    group = "verification"
    description = "Runs ktlint and detekt on every module."
}

val detektSources = listOf("commonMain", "commonTest", "jvmMain", "jvmTest", "wasmJsMain", "wasmJsTest", "main", "test")
    .map { "src/$it/kotlin" }

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    configure<KtlintExtension> {
        version.set(rootProject.libs.versions.ktlint)
        coloredOutput.set(false)
    }
    configure<DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        source.from(detektSources)
    }
    // detekt must run on the Kotlin compiler it was built with.
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(io.gitlab.arturbosch.detekt.getSupportedKotlinVersion())
            }
        }
    }
    tasks.withType<Detekt>().configureEach { jvmTarget = "21" }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        maxHeapSize = "1g"
        maxParallelForks = 2
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    unitTests { dependsOn(tasks.withType<Test>().matching { it.name == "test" || it.name == "jvmTest" }) }
    lint {
        dependsOn(tasks.matching { it.name == "ktlintCheck" })
        dependsOn(tasks.matching { it.name == "detekt" })
    }
}
