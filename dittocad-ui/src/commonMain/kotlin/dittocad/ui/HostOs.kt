package dittocad.ui

/** The system dittoCAD runs on, where its conventions differ: the file picker's keys and places. */
enum class HostOs {
    WINDOWS,
    MAC,
    LINUX,
    ;

    companion object {
        /** The system [name] names, as the JVM's `os.name` or a browser's platform says it; Linux and the rest alike. */
        fun of(name: String): HostOs = when {
            name.startsWith("Win", ignoreCase = true) -> WINDOWS
            name.startsWith("Mac", ignoreCase = true) || name.contains("Darwin", ignoreCase = true) -> MAC
            else -> LINUX
        }
    }
}

/** The system this runs on. */
internal expect val HOST_OS: HostOs
