import com.isycat.fluent.codegen.FluentMode
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// Every word the interface shows, compiled from dittocad-ui/src/fluent/strings/<language>/*.ftl, where the interface's
// authors keep them; English is the reference, and a message a language lacks shows in English. The code generated
// from them is three times the interface's own, and Kotlin compiles a multiplatform module whole whenever one of its
// files changes (KT-62686): kept apart, an edit to the interface compiles only the interface, and an edit to a message's
// words compiles only this.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    id("com.isycat.fluent") version "0.2.0"
}

fluent {
    bundles.register("strings") {
        sourceDir.set(rootProject.layout.projectDirectory.dir("dittocad-ui/src/fluent/strings"))
        packageName.set("dittocad.ui.l10n")
        locale.set("en")
        mode.set(FluentMode.SWAPPABLE)
        useIsolating.set(false)
    }
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }
}
