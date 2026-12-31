// The app's artwork (branding/) scaled into the icons the desktop app and the web site are packed with. A module of its
// own, so building the site compiles this alone rather than the desktop app.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    // compose-lib's icon files and opening card, at the version the editor module host brings.
    implementation(libs.editor.module.frame)
    implementation(libs.compose.lib)
}

// The app icon artwork (branding/icon_2.png rounded tile + branding/icon_mark.png borderless mark) scaled by AppIcon.kt.
val artFile = rootProject.layout.projectDirectory.file("branding/icon_2.png")
val markFile = rootProject.layout.projectDirectory.file("branding/icon_mark.png")
val iconFolder = layout.buildDirectory.dir("icons")
tasks.register<JavaExec>("appIcons") {
    description = "Scales branding/icon_2.png and branding/icon_mark.png into the exe, window, app and site icons"
    classpath = files(sourceSets["main"].output.classesDirs, configurations.runtimeClasspath)
    mainClass.set("dittocad.art.AppIconKt")
    systemProperty("java.awt.headless", "true")
    // Locals so the configuration cache keeps the files rather than this script.
    val (art, mark, out) = Triple(artFile, markFile, iconFolder)
    inputs.file(art)
    inputs.file(mark)
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                art.asFile.absolutePath,
                mark.asFile.absolutePath,
                out.get().asFile.absolutePath,
            )
        },
    )
    outputs.dir(out)
    // Only what this run writes is there afterwards.
    doFirst { out.get().asFile.deleteRecursively() }
}
