package dittocad.ui

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Choices kept in a properties file at [file], written whole on every change, through a temporary file beside it. */
class FilePreferences(private val file: Path) : Preferences {
    private val values = Properties().apply { if (Files.exists(file)) Files.newBufferedReader(file).use(::load) }

    override fun get(key: String): String? = values.getProperty(key)

    override fun set(key: String, value: String?) {
        if (value == null) values.remove(key) else values.setProperty(key, value)
        Files.createDirectories(file.toAbsolutePath().parent)
        val written = file.resolveSibling("${file.fileName}.writing")
        Files.newBufferedWriter(written).use { values.store(it, null) }
        Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
