package dittocad.render

import java.io.File

/**
 * The command that runs [mainClass] in a JVM of its own, on this JVM's Java and classpath, with [options] before it. The
 * classpath goes in an argument file the JVM reads, never on the command line: Windows refuses a command line over
 * 32,767 characters, and the classpath of the jars in Gradle's cache, the editor module host's among them, is longer.
 * The file is deleted as this JVM ends.
 */
fun childJvm(mainClass: String, options: List<String> = emptyList()): List<String> {
    val java = File(System.getProperty("java.home"), "bin/java").path
    val arguments = File.createTempFile("classpath", ".args").apply {
        deleteOnExit()
        // The argument file's own quoting: each backslash doubled, the path in quotes, so spaces and drive letters hold.
        writeText("-cp \"" + System.getProperty("java.class.path").replace("\\", "\\\\") + "\"\n")
    }
    return listOf(java) + options + listOf("@${arguments.path}", mainClass)
}
