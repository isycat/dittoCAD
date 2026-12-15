package dittocad.bench

import java.io.File
import java.lang.instrument.ClassDefinition
import java.lang.instrument.Instrumentation
import java.util.zip.CRC32

/**
 * The classes compiled into folders of this JVM's class path, put in place of the running ones as they are compiled
 * again: a method's new body runs from its next call on, and what the JVM holds (files read, corpora parsed) stays.
 * Started as the JVM's agent, `-javaagent:<jar>=<folders>`, the jar's manifest naming this class as its `Premain-Class`
 * and the folders separated as a class path is. The JVM puts back only methods' bodies: a change that adds or takes
 * away a method or a field is refused ([Reload.Refused]), and the JVM must start again to run it.
 */
object ClassReloads {
    @Volatile
    private var instrumentation: Instrumentation? = null

    private var folders: List<File> = emptyList()

    private var compiled: Map<String, Long> = emptyMap()

    @JvmStatic
    fun premain(watched: String?, given: Instrumentation) {
        folders = watched.orEmpty().split(File.pathSeparatorChar).filter(String::isNotEmpty).map(::File)
        compiled = snapshot()
        instrumentation = given
    }

    /** The classes compiled again since the last reload put in place of the loaded ones; those not loaded yet load anew. */
    @Synchronized
    fun reload(): Reload {
        val agent = instrumentation ?: return Reload.Refused("the JVM was started without the agent")
        val now = snapshot()
        val changed = now.filter { (name, sum) -> compiled[name] != sum }.keys
        val system = ClassLoader.getSystemClassLoader()
        val loaded = agent.allLoadedClasses.filter { it.classLoader == system && it.name in changed }.associateBy { it.name }
        val definitions = loaded.map { (name, type) -> ClassDefinition(type, bytesOf(name)) }
        // A change the JVM refuses leaves those before it in place: the JVM then starts again.
        return runCatching { definitions.forEach { agent.redefineClasses(it) } }.fold(
            {
                compiled = now
                Reload.Done(definitions.size, changed.size - definitions.size)
            },
            { Reload.Refused("${it::class.simpleName}: ${it.message}") },
        )
    }

    private fun snapshot(): Map<String, Long> = folders.flatMap { folder ->
        folder.walkTopDown().filter { it.isFile && it.name.endsWith(CLASS) }.map { file ->
            className(folder, file) to CRC32().apply { update(file.readBytes()) }.value
        }
    }.toMap()

    private fun className(folder: File, file: File) = file.relativeTo(folder).path.removeSuffix(CLASS).replace(File.separatorChar, '.')

    private fun bytesOf(name: String): ByteArray {
        val path = name.replace('.', File.separatorChar) + CLASS
        return folders.map { File(it, path) }.first(File::isFile).readBytes()
    }

    /** What a reload did: [Done], with the classes put in place and those compiled again but not loaded yet, or [Refused]. */
    sealed interface Reload {
        data class Done(val redefined: Int, val notLoaded: Int) : Reload

        data class Refused(val why: String) : Reload
    }
}

private const val CLASS = ".class"
