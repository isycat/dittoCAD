package dittocad.desktop

import dittocad.code.Checked
import dittocad.code.kotlin.KotlinScripts
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/**
 * Run on the Java runtime the exe ships with (`gradlew :dittocad-desktop:runtimeCheck`): a user's Kotlin script runs
 * on it, through kotl, over its collections, ranges and text, the updater's way to the releases loads, and the app's jar
 * holds every class of the Kotlin standard library it was built with. Exits with 1, naming what failed, otherwise.
 */
fun main(args: Array<String>) {
    val (appJar, stdlibJar) = args
    val source = """
        val sides = listOf(4, 1, 3, 2).sorted().map { it * 2 }.filter { it > 2 }
        val steps = (1..3).toList().size
        val name = "plate" + "s"
        volume("${'$'}{name}_1", box(sides.size.mm, steps.mm, 2.mm))
    """.trimIndent()
    val failures = buildList {
        when (val run = KotlinScripts().run(source, emptyMap())) {
            is Checked.Rejected -> add("the script was refused: ${run.diagnostics.joinToString { it.message }}")
            is Checked.Accepted -> run.value.declarations.bodies.size.takeIf { it != 1 }?.let { add("the script made $it bodies, not 1") }
        }
        runCatching { Class.forName("toolkit.shell.Web") }.onFailure { add("the updater can't reach the releases: $it") }
        val shipped = kotlinClasses(appJar)
        val missing = kotlinClasses(stdlibJar) - shipped
        if (missing.isNotEmpty()) {
            add(
                "${missing.size} Kotlin standard library classes are missing from the app's jar, ${missing.first()} first",
            )
        }
    }
    println("Java ${Runtime.version()}, modules: ${ModuleLayer.boot().modules().map { it.name }.sorted().joinToString(",")}")
    failures.forEach { System.err.println(it) }
    if (failures.isNotEmpty()) exitProcess(1)
    println("A Kotlin script runs on this runtime, and the app's jar holds the whole Kotlin standard library.")
}

private fun kotlinClasses(jar: String): Set<String> = ZipFile(jar).use { zip ->
    zip.entries().asSequence().map { it.name }.filter { it.startsWith("kotlin/") && it.endsWith(".class") }.toSet()
}
