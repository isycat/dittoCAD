import dittocad.packing.gitHubSignIn
import dittocad.packing.licences
import dittocad.packing.traceNotices
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.attributes.Attribute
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
        // Only the file choices belong to the window. The editor runs in its own Wasm program.
        wasmJsMain { kotlin.srcDir(rootProject.file("dittoTRACE/dittotrace-app/src/design/kotlin")) }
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

// Resolve the guest's libraries for About without linking them into the CAD program.
val circuitLibraries by configurations.creating {
    isCanBeConsumed = false
    val wasm = configurations["wasmJsRuntimeClasspath"].attributes
    fun <T : Any> copyAttribute(key: Attribute<T>) {
        attributes.attribute(key, checkNotNull(wasm.getAttribute(key)))
    }
    wasm.keySet().forEach { copyAttribute(it) }
}
dependencies { circuitLibraries("dittoTRACE:dittotrace-app") }

val trace = rootProject.layout.projectDirectory.dir("dittoTRACE")
val traceBuild = gradle.includedBuild("dittoTRACE")
val packedLicences = licences(configurations["wasmJsRuntimeClasspath"], circuitLibraries, pageLibraries) {
    also.addAll("file:jetbrains-mono", "file:trace-mark")
    traceNotices(trace)
}

fun Configuration.browserHost() = incoming.artifacts.resolvedArtifacts.map { artifacts ->
    val modules = artifacts.mapNotNull { it.id.componentIdentifier as? ModuleComponentIdentifier }
        .associate { "${it.group}:${it.module}" to it.version }
    val frame = modules.getValue("com.isycat:editor-module-frame-wasm-js")
    val skiko = modules.getValue("org.jetbrains.skiko:skiko-wasm-js")
    "host $frame and Skiko $skiko"
}

val site = layout.buildDirectory.dir("site")

// The CAD page, circuit editor and STEP worker share one set of browser libraries and fonts.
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
    val windowHost = configurations["wasmJsRuntimeClasspath"].browserHost()
    val guestHost = circuitLibraries.browserHost()
    inputs.property("windowHost", windowHost)
    inputs.property("guestHost", guestHost)
    doFirst {
        check(windowHost.get() == guestHost.get()) {
            "dittoCAD uses ${windowHost.get()}, dittoTRACE uses ${guestHost.get()}. Both must use the same versions."
        }
    }
    dependsOn(traceBuild.task(":dittotrace-desktop:page"))
    from(trace.dir("dittotrace-desktop/build/page")) {
        into("circuits")
        include("*.mjs", "*.wasm", "custom-formatters.js")
        exclude("skiko.mjs", "skiko.wasm", "js-reexport-symbols.mjs")
        filesMatching("*.mjs") {
            // Workers resolve imports beside their program without the page's import map.
            filter { line ->
                line.replace("./js-joda/js-joda.esm.js", "../js-joda/js-joda.esm.js")
                    .replace("./skiko.mjs", "../skiko.mjs")
                    .replace("./js-reexport-symbols.mjs", "../js-reexport-symbols.mjs")
            }
        }
    }
    from(pageSkiko.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
        include("skiko.mjs", "skiko.wasm", "js-reexport-symbols.mjs")
    }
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
        rootProject.file("dittoTRACE/dittotrace-app/samples/blinking-light"),
    )
}

// `gradlew :dittocad-web:link`: what the landing check builds of the browser app. Both editors and the STEP worker link
// in the development build: half the time of the production link (68 s to 139 s for the app), and no optimising step
// (Binaryen's wasm-opt), which takes minutes of every core. The site, deploys and the daily check build production.
tasks.register("link") {
    description = "Links the browser app, circuit editor and STEP worker, development build"
    group = "verification"
    dependsOn("compileDevelopmentExecutableKotlinWasmJs")
    dependsOn(project(":dittocad-exchange-worker").tasks.named("compileDevelopmentExecutableKotlinWasmJs"))
    dependsOn(traceBuild.task(":dittotrace-desktop:compileDevelopmentExecutableKotlinWasmJs"))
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
