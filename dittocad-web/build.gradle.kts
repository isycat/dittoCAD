import org.gradle.kotlin.dsl.support.serviceOf
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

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
            // The model drawn by the GPU, through kool on WebGPU, where the page asks for it.
            implementation(project(":dittocad-render"))
            implementation("de.fabmax.kool:kool-core:0.20.0-SNAPSHOT")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinx.coroutines.get()}")
        }
    }
}

// What the app's module imports besides itself: Compose's Skia for the browser, and js-joda.
val pageLibraries: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    pageLibraries(libs.skiko.web)
    pageLibraries(libs.js.joda)
}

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
    from(pageLibraries.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
        include("skiko.mjs", "skiko.wasm", "js-reexport-symbols.mjs")
        include("META-INF/resources/webjars/js-joda__core/*/dist/js-joda.esm.js")
        // Its BSD licence goes where it goes.
        include("META-INF/resources/webjars/js-joda__core/*/LICENSE")
        eachFile { if (relativePath.segments.contains("webjars")) path = "js-joda/$name" }
        includeEmptyDirs = false
    }
    from(rootProject.layout.projectDirectory.dir("compose-lib/src/commonMain/composeResources")) {
        into("composeResources/com.isycat.compose.resources")
    }
    from(layout.projectDirectory.dir("page"))
    from(rootProject.layout.projectDirectory.file("branding/icon_2.png")) { rename { "icon.png" } }
    into(site)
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
