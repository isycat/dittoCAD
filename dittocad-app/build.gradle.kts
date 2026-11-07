plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":dittocad-model"))
    implementation(project(":dittocad-viewport"))
    implementation(project(":dittocad-constraints"))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.lib)
    implementation(libs.kotlinx.coroutines.swing)
    runtimeOnly(libs.skiko.windows)
    runtimeOnly(libs.skiko.linux)
    runtimeOnly(libs.skiko.macos.x64)
    runtimeOnly(libs.skiko.macos.arm64)
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
}

application {
    mainClass.set("dittocad.app.MainKt")
}

tasks.test {
    // Off-screen rendering only: the tests draw into images and never open a window.
    systemProperty("java.awt.headless", "true")
}

/** Renders the window's content off-screen to images, without opening a window: `gradlew :dittocad-app:snapshot`. */
val snapshot by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Renders the app's window content off-screen to build/snapshots."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.app.MainKt")
    val folder = layout.buildDirectory.dir("snapshots").get().asFile
    args("--snapshot", folder.resolve("app.png").path, "--select-hole")
    systemProperty("java.awt.headless", "true")
    outputs.dir(folder)
    outputs.upToDateWhen { false }
}
