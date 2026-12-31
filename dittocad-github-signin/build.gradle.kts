// The GitHub sign-in endpoint: a server of a few requests beside the web app, which holds the GitHub App's secret for
// the one exchange GitHub asks it for, and keeps nothing. It is no part of the app: nothing here depends on dittoCAD.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

application {
    mainClass.set("dittocad.github.signin.MainKt")
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}
