package dittocad.ui

import dittocad.model.document.ProjectFiles
import dittocad.model.document.Yaml
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The saves of the project whose own file is [root]: each leaves all of its files as they were or all as they are saved.
 *
 * Every file is first written and flushed beside the one it replaces, and each one replaced or taken away is kept beside
 * it too. A note of them all stands beside [root], its name saying how far the save is ([Stage]), and moves from one
 * stage to the next in one step. A save that fails puts back what it changed. One cut off, its program killed or the
 * power gone, is settled the next time the project is read or saved ([settle]): finished where its files were being
 * replaced, as all of them are on the disk by then; put back where it was being put back; else its leftovers cleared.
 *
 * [changing] is told each change before it is made.
 */
internal class ProjectSave(private val root: Path, private val changing: (Path) -> Unit = {}) {
    private val directory: Path = root.toAbsolutePath().normalize().parent

    /** How far a save is, as its note's name says. */
    private enum class Stage(val ending: String) {
        /** The project's files are whole, as they were or as saved; what stands beside them is left over. */
        BESIDE(".saving$WRITING"),
        REPLACING(".replacing$WRITING"),
        PUTTING_BACK(".restoring$WRITING"),
    }

    /** The files a save writes, those of them [added] where there was none, and those it takes away, by their places. */
    private class Changed(val written: List<String>, val added: Set<String>, val gone: List<String>) {
        val replaced: List<String> get() = written.filter { it !in added } + gone
        val all: List<String> get() = written + gone
    }

    /** Writes [files], each by its place under the project, and takes away those at [gone]; [settle] comes first. */
    fun write(files: Map<String, String>, gone: Set<String>) {
        // The project's own file first: a save cut off just after is found by opening it.
        val written = files.keys.sortedBy { it != root.fileName.toString() }
        val save = Changed(written, written.filterNot { Files.exists(at(it)) }.toSet(), gone.filter { Files.exists(at(it)) })
        try {
            change(note(Stage.BESIDE)) { writeFlushed(it, textOf(save).encodeToByteArray()) }
            putBeside(save, files)
            enter(Stage.BESIDE, Stage.REPLACING)
        } catch (failed: IOException) {
            clear(save)
            throw failed
        }
        try {
            replace(save)
        } catch (failed: IOException) {
            undo(save, failed)
            throw failed
        }
        clear(save)
    }

    /** Settles a save of the project cut off before it ended, so its files are whole; nothing where there is none. */
    fun settle() {
        when (val stage = Stage.entries.lastOrNull { Files.exists(note(it)) }) {
            null -> Unit
            // A note cut off as it was written stands alone: nothing was put beside the files yet.
            Stage.BESIDE -> clear(read(stage) ?: Changed(emptyList(), emptySet(), emptyList()))
            else -> {
                val save = read(stage) ?: throw IOException("${note(stage)} does not say what was being saved")
                if (stage == Stage.REPLACING) replace(save) else putBack(save)
                clear(save)
            }
        }
    }

    private fun putBeside(save: Changed, files: Map<String, String>) {
        save.written.forEach { place ->
            Files.createDirectories(at(place).parent)
            change(writing(place)) { writeFlushed(it, files.getValue(place).encodeToByteArray()) }
        }
        save.replaced.forEach { place ->
            change(before(place)) { kept ->
                Files.deleteIfExists(kept)
                // A second name for the file costs nothing to make; a disk that gives none has it copied.
                try {
                    Files.createLink(kept, at(place))
                } catch (_: UnsupportedOperationException) {
                    writeFlushed(kept, Files.readAllBytes(at(place)))
                } catch (_: IOException) {
                    writeFlushed(kept, Files.readAllBytes(at(place)))
                }
            }
        }
        flushDirectories(save)
    }

    /** Puts each file in its place and takes away those gone; one done already, before the save was cut off, is passed over. */
    private fun replace(save: Changed) {
        save.written.filter { Files.exists(writing(it)) }.forEach { place -> change(at(place)) { moveOver(writing(place), it) } }
        save.gone.forEach { place -> change(at(place)) { Files.deleteIfExists(it) } }
        flushDirectories(save)
        enter(Stage.REPLACING, Stage.BESIDE)
    }

    /** Takes back what [replace] did before it [failed]; what could not be is named in what is thrown. */
    private fun undo(save: Changed, failed: IOException) {
        try {
            enter(Stage.REPLACING, Stage.PUTTING_BACK)
            putBack(save)
        } catch (again: IOException) {
            throw IOException(
                Language.spoken.pickerProjectNotPutBack(why = failed.message.orEmpty(), files = changed(save).joinToString()),
                failed.also { it.addSuppressed(again) },
            )
        }
        clear(save)
    }

    /** Puts every file back that can be, then fails with the first that could not. */
    private fun putBack(save: Changed) {
        val failures = changed(save).mapNotNull { place ->
            failureOf { change(at(place)) { if (place in save.added) Files.delete(it) else moveOver(before(place), it) } }
        }
        failures.firstOrNull()?.let { throw it }
        flushDirectories(save)
        enter(Stage.PUTTING_BACK, Stage.BESIDE)
    }

    /** The files not as they were before [save]: those it put in their place and those it took away. */
    private fun changed(save: Changed): List<String> =
        save.written.filter { !Files.exists(writing(it)) && Files.exists(if (it in save.added) at(it) else before(it)) } +
            save.gone.filter { !Files.exists(at(it)) && Files.exists(before(it)) }

    /** Clears what stands beside the files, and the directories left empty; the note stays while anything it names does. */
    private fun clear(save: Changed) {
        val left = save.all.flatMap { listOf(writing(it), before(it)) }.mapNotNull { beside ->
            failureOf { if (Files.exists(beside)) change(beside) { Files.delete(it) } }
        } + save.all.map { at(it).parent }.distinct().sortedByDescending { it.nameCount }.mapNotNull { failureOf { clearEmpty(it) } }
        if (left.isEmpty()) failureOf { change(note(Stage.BESIDE)) { Files.deleteIfExists(it) } }
    }

    /** Takes away [from] and each directory above it, up to the project's own, that holds nothing. */
    private fun clearEmpty(from: Path) = generateSequence(from) { it.parent }.takeWhile { it != directory }
        .filter { Files.isDirectory(it) }
        .takeWhile { empty -> Files.newDirectoryStream(empty).use { !it.iterator().hasNext() } }
        .forEach { empty -> change(empty) { Files.delete(it) } }

    private fun enter(from: Stage, to: Stage) {
        change(note(to)) { moveOver(note(from), it) }
        flushDirectory(directory)
    }

    private fun flushDirectories(save: Changed) = save.all
        .flatMap { place -> generateSequence(at(place).parent) { it.parent }.takeWhile { it != directory } + directory }
        .distinct().filter { Files.isDirectory(it) }.forEach(::flushDirectory)

    private fun change(path: Path, make: (Path) -> Unit) {
        changing(path)
        make(path)
    }

    private fun failureOf(work: () -> Unit): IOException? = try {
        work()
        null
    } catch (failed: IOException) {
        failed
    }

    private fun at(place: String): Path = directory.resolve(place)

    private fun writing(place: String): Path = directory.resolve(place + WRITING)

    private fun before(place: String): Path = directory.resolve("$place.before$WRITING")

    private fun note(stage: Stage): Path = directory.resolve("${root.fileName}${stage.ending}")

    private fun textOf(save: Changed): String {
        fun places(of: Collection<String>) = JsonArray(of.map(::JsonPrimitive))
        return Yaml.write(
            JsonObject(
                mapOf(
                    FILES to places(save.written),
                    ADDED to places(save.added),
                    GONE to places(save.gone),
                    WHOLE to JsonPrimitive(true),
                ),
            ),
        )
    }

    /** What the note at [stage] says; null where it was cut off as it was written, or names a file that is no project's. */
    private fun read(stage: Stage): Changed? {
        val text = Files.readAllBytes(note(stage)).decodeToString()
        val tree = runCatching { Yaml.read(text).jsonObject }.getOrNull()?.takeIf { WHOLE in it } ?: return null
        fun places(of: String) = tree[of]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        return Changed(places(FILES), places(ADDED).toSet(), places(GONE)).takeIf { save ->
            save.all.all(::isOwn) && save.added.all(::isOwn)
        }
    }

    // A project may come from anyone: its note reaches no file outside it.
    private fun isOwn(place: String): Boolean = place.endsWith(".${ProjectFiles.EXTENSION}") && at(place).normalize().startsWith(directory)

    private companion object {
        const val FILES = "files"
        const val ADDED = "added"
        const val GONE = "gone"

        /** Written last, so a note cut off as it was written is told from a whole one. */
        const val WHOLE = "whole"
    }
}
