import dittocad.packing.gitHubSignIn
import dittocad.packing.licences
import org.gradle.kotlin.dsl.support.serviceOf
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

// The browser app: the interface (dittocad-ui) in a page. The compiler's own ES modules and Wasm are served as they are,
// with what they import beside them, all from Maven: nothing here uses Node, npm, Yarn or a bundler.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("dittocad")
        d8()
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":dittocad-ui"))
            // Which build this is, for a bug report to name.
            implementation(project(":dittocad-revision"))
            // The model drawn by the GPU, through kool on WebGPU, where the page asks for it.
            implementation(project(":dittocad-render"))
            implementation("de.fabmax.kool:kool-core:0.20.0-SNAPSHOT")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinx.coroutines.get()}")
        }
    }
}

// What the app's module imports besides itself: js-joda, and Compose's Skia for the browser.
val pageLibraries: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

// The interface's fonts, which the page fetches from beside it: the editor module host's page jar.
val pageFonts: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

// Skia's skiko.mjs and skiko.wasm are the browser runtime skiko publishes beside its Kotlin library, and are always of the
// version the app's module is compiled against, whatever Compose or the editor host brings: from any other, the module's
// imports can be missing and the page stays blank.
val pageSkiko: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("skiko-runtime"))
        attribute(KotlinPlatformType.attribute, KotlinPlatformType.wasm)
    }
    shouldResolveConsistentlyWith(configurations["wasmJsRuntimeClasspath"])
}

// compose-lib's resources, which its parts fetch from beside the page: its fonts and code themes.
val pageResources: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("kotlin-multiplatformresourcesjs"))
        attribute(KotlinPlatformType.attribute, KotlinPlatformType.wasm)
    }
    shouldResolveConsistentlyWith(configurations["wasmJsRuntimeClasspath"])
}

dependencies {
    pageResources(libs.compose.lib)
    pageLibraries(libs.js.joda)
    pageFonts("com.isycat:toolkit-widgets-wasm-js:${libs.versions.editor.module.host.get()}:page@jar")
    pageSkiko(libs.skiko.web)
}

// What the site is packed with that others made, for the app's About dialog, which fetches it from beside the page.
val packedLicences = licences(configurations["wasmJsRuntimeClasspath"], pageLibraries) { also.add("file:jetbrains-mono") }

val site = layout.buildDirectory.dir("site")

// `gradlew :dittocad-web:site`: the page, the app's optimised module, the STEP worker's, Skia, js-joda, and compose-lib's fonts at the
// paths the app fetches them from, in build/site.
val siteTask = tasks.register<Sync>("site") {
    description = "Builds the browser app into build/site"
    group = "build"
    val archives = serviceOf<ArchiveOperations>()
    val compiled = tasks.named("wasmJsProductionExecutableCompileSync")
    dependsOn(compiled)
    // The optimised .wasm, and the compiler's own .mjs beside it: the optimising step watches only the .wasm, so its copy
    // of the .mjs stays as it was when a change touches a @JsFun body alone.
    val executable = "compileSync/wasmJs/main/productionExecutable"
    from(layout.buildDirectory.dir("$executable/optimized")) { include("*.wasm") }
    from(layout.buildDirectory.dir("$executable/kotlin")) { include("*.mjs") }
    // The STEP worker's own module, beside the page's: the page starts it as a Web Worker at the first STEP file.
    val worker = project(":dittocad-exchange-worker")
    dependsOn(worker.tasks.named("wasmJsProductionExecutableCompileSync"))
    from(worker.layout.buildDirectory.dir("$executable/optimized")) { include("*.wasm") }
    from(worker.layout.buildDirectory.dir("$executable/kotlin")) { include("*.mjs") }
    from(pageSkiko.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) { include("skiko.mjs", "skiko.wasm") }
    from(pageLibraries.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
        include("META-INF/resources/webjars/js-joda__core/*/dist/js-joda.esm.js")
        eachFile { if (relativePath.segments.contains("webjars")) path = "js-joda/$name" }
        includeEmptyDirs = false
    }
    // Their licences are in the list About shows (packedLicences), not files of the site.
    val listed = listOf("**/*LICENSE*", "**/NOTICE*")
    from(pageResources.elements.map { zips -> zips.map { archives.zipTree(it.asFile) } }) { exclude(listed) }
    from(pageFonts.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) { exclude(listed + "META-INF/**") }
    from(packedLicences)
    val signIn = gitHubSignIn()
    inputs.property("gitHubSignIn", signIn)
    from(layout.projectDirectory.dir("page")) {
        filesMatching("github-return.html") { filter { it.replace("%APP%", "dittoCAD") } }
        filesMatching("index.html") {
            filter { it.replace("name=\"dittocad-github\" content=\"\"", "name=\"dittocad-github\" content=\"${signIn.get()}\"") }
        }
    }
    // The app's own artwork, scaled as the desktop's: the mark the app shows, and the rounded tile as the tab's icon.
    val appIcons = project(":dittocad-art").tasks.named("appIcons")
    from(appIcons) { include("app-icon.png") }
    from(appIcons) {
        include("window-icon.png")
        rename { "icon.png" }
    }
    into(site)
}

// `gradlew :dittocad-web:startCheck`: the site opened in a headless browser, failing unless the app starts and draws.
tasks.register<Exec>("startCheck") {
    description = "Opens build/site in a headless browser and fails unless the app starts"
    group = "verification"
    dependsOn(siteTask)
    val java = serviceOf<JavaToolchainService>().launcherFor {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get().toInt()))
    }
    executable = java.get().executablePath.asFile.absolutePath
    args(
        rootProject.file("tools/cdp/StartCheck.java"),
        site.get().asFile,
        layout.buildDirectory.dir("start-check").get().asFile,
        rootProject.file("samples/sample-model.dittocad"),
    )
}

// `gradlew :dittocad-web:link`: what the landing check builds of the browser app. The app and its STEP worker linked,
// in the development build: half the time of the production link (68 s to 139 s for the app), and no optimising step
// (Binaryen's wasm-opt), which takes minutes of every core. The site, deploys and the daily check build production.
tasks.register("link") {
    description = "Links the browser app and its STEP worker, development build"
    group = "verification"
    dependsOn("compileDevelopmentExecutableKotlinWasmJs")
    dependsOn(project(":dittocad-exchange-worker").tasks.named("compileDevelopmentExecutableKotlinWasmJs"))
}

// `gradlew :dittocad-web:serve`: the site at http://localhost:8080 through the JDK's own file server, with the types
// browsers need for modules and Wasm (serve/content-types.properties), until stopped.
tasks.register<Exec>("serve") {
    description = "Serves build/site at http://localhost:8080 until stopped"
    group = "application"
    dependsOn(siteTask)
    val java = serviceOf<JavaToolchainService>().launcherFor {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get().toInt()))
    }
    val types = layout.projectDirectory.file("serve/content-types.properties").asFile
    val folder = site.get().asFile
    executable = java.get().executablePath.asFile.absolutePath
    args("-Dcontent.types.user.table=$types", "-m", "jdk.httpserver", "-d", folder.absolutePath, "-p", "8080", "-b", "127.0.0.1")
}
