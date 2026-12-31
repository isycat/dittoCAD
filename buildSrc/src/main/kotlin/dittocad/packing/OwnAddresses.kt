package dittocad.packing

import org.gradle.api.Project
import org.gradle.api.provider.Provider
import java.io.File
import java.util.Properties

/** The addresses hosting gives a site of its own. People see our domains alone, so none of these is ever built in. */
private val HOSTING = listOf("firebaseapp.com", ".web.app", ".run.app")

/**
 * The address GitHub is signed in to through, which ends in `/`: `githubSignIn=` in hosting.local.properties, or
 * -PgithubSignIn=. Empty where none is said, and then the build offers no GitHub.
 */
fun Project.gitHubSignIn(): Provider<String> = providers.gradleProperty("githubSignIn").orElse(
    providers.fileContents(rootProject.layout.projectDirectory.file("hosting.local.properties")).asText.map { text ->
        Properties().apply { load(text.reader()) }.getProperty("githubSignIn").orEmpty()
    },
).orElse("").map { address ->
    require(address.isEmpty() || (address.startsWith("https://") && address.endsWith("/"))) { "githubSignIn is no https address ending in /" }
    require(HOSTING.none { it in address }) { "githubSignIn is a hosting address, not a domain of our own" }
    address
}

/** The files of [folder] a hosting address stands in, as text or as a compiled module keeps its words, each with that address. */
fun hostingAddressesIn(folder: File): List<String> = folder.walkTopDown().filter(File::isFile).flatMap { file ->
    val bytes = file.readBytes()
    // A module keeps words a byte a letter or two.
    val texts = listOf(String(bytes, Charsets.ISO_8859_1), String(bytes, Charsets.UTF_16LE), String(bytes, 1.coerceAtMost(bytes.size), (bytes.size - 1).coerceAtLeast(0), Charsets.UTF_16LE))
    HOSTING.filter { address -> texts.any { address in it } }.map { "${file.relativeTo(folder)}: $it" }
}.toList()
