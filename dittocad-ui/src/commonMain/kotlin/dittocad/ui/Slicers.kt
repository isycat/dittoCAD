package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A slicer meshes are sent to: its [name], how it is started for a file, [launch] ([SlicerLaunch]), and the [form] the
 * mesh is sent in.
 */
data class Slicer(val name: String, val launch: String, val form: MeshForm = MeshForm.THREE_MF)

/** A mesh file written for a slicer: where it is, as a path and as a `file:` address. */
class SentFile(val path: String, val uri: String)

/**
 * How a slicer is started for a file, from its launch template: an address, as `bambustudio://open?file=$uri`, which
 * the system opens with whatever program claims its scheme; or a program and its arguments, as
 * `"C:\Program Files\Bambu Studio\bambu-studio.exe" "$file"`, run as given. `$file` is the file's path and `$uri` its
 * `file:` address; a template with neither has the file added at its end.
 */
sealed interface SlicerLaunch {
    /** An address for the system to open. */
    data class Address(val address: String) : SlicerLaunch

    /** A program to run, then its arguments: words split at spaces outside double quotes, the quotes taken away. */
    data class Program(val words: List<String>) : SlicerLaunch

    companion object {
        /** Whether [template] starts a slicer by an address rather than a program. */
        fun isAddress(template: String): Boolean = SCHEME.containsMatchIn(template.trim())

        /** The program [template] runs, or null where it opens an address or names none. */
        fun programOf(template: String): String? = if (isAddress(template)) null else words(template).firstOrNull()

        /** How [template] starts its slicer for [file]. */
        fun of(template: String, file: SentFile): SlicerLaunch {
            val trimmed = template.trim()
            val placed = FILE in trimmed || URI in trimmed
            return if (isAddress(trimmed)) {
                Address(if (placed) filled(trimmed, file) else trimmed + file.uri)
            } else {
                val words = words(trimmed).map { filled(it, file) }
                Program(if (placed) words else words + file.path)
            }
        }

        private fun filled(text: String, file: SentFile) = text.replace(FILE, file.path).replace(URI, file.uri)

        private fun words(template: String): List<String> = WORD.findAll(template).map { match ->
            match.groupValues[1].ifEmpty { match.groupValues[2] }
        }.filter { it.isNotEmpty() }.toList()

        private const val FILE = "\$file"
        private const val URI = "\$uri"

        // A scheme as an address starts: letters, digits, +, - and . after a letter, then ://.
        private val SCHEME = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*://""")

        // A quoted run, or a run of anything but spaces.
        private val WORD = Regex(""""([^"]*)"|(\S+)""")
    }
}

/** How the platform hands a mesh to a slicer: where a desktop's programs run. */
interface SlicerLauncher {
    /** The slicers installed on this system, listed until the user changes the list, as they are started here. */
    val builtIns: List<Slicer>

    /** Whether the program [template] runs is on this machine; null where that cannot be told, as for an address. */
    fun found(template: String): Boolean?

    /** Writes [file], a mesh in [form], where [slicer] can read it, and starts [slicer] with it; fails with why. */
    suspend fun send(file: MeshFile, form: MeshForm, slicer: Slicer)
}

/**
 * The slicers meshes are sent to, kept in [preferences]: the slicers the platform finds installed ([SlicerLauncher.builtIns]) until
 * the user changes it, and the one Export and Print use, [chosen]. Only where the platform can start programs
 * ([launcher]) can anything be sent.
 */
class Slicers(private val preferences: Preferences, private val launcher: SlicerLauncher?) {
    /** Whether meshes can be sent to slicers here at all. */
    val possible: Boolean get() = launcher != null

    // Read at first use, not when the workspace is made: the platform may still be looking for what is installed.
    private val kept by lazy { mutableStateOf(load()) }

    var entries: List<Slicer>
        get() = kept.value
        private set(next) {
            kept.value = next
        }

    private var chosenName: String? by mutableStateOf(preferences[CHOSEN])

    /** The slicer Export and Print use: the one last chosen in Export, or else the first found on this machine, or else the first. */
    val chosen: Slicer? get() = entries.firstOrNull { it.name == chosenName }
        ?: entries.firstOrNull { found(it) == true }
        ?: entries.firstOrNull()

    /** Whether [slicer]'s program is on this machine; null where that cannot be told. */
    fun found(slicer: Slicer): Boolean? = launcher?.found(slicer.launch)

    /** Whether [slicer] is started by a program that is not on this machine. */
    fun missing(slicer: Slicer): Boolean = slicer.launch.isNotBlank() && found(slicer) == false

    /** Uses [slicer] in Export and for Print from now on. */
    fun choose(slicer: Slicer) {
        chosenName = slicer.name
        preferences[CHOSEN] = slicer.name
    }

    /** Adds a slicer of a name no other has, with nothing to start yet, at the end of the list. */
    fun add() = change(
        entries + Slicer(
            generateSequence(1) {
                it
            }.map { "$NEW_NAME $it" }.first { name -> entries.none { it.name == name } },
            "",
        ),
    )

    /** Puts [next] in place of the slicer at [index], the chosen one kept chosen under a new name. */
    fun edit(index: Int, next: Slicer) {
        val was = entries.getOrNull(index) ?: return
        change(entries.mapIndexed { at, slicer -> if (at == index) next else slicer })
        if (was.name == chosenName) choose(next)
    }

    /** Takes the slicer at [index] off the list. */
    fun remove(index: Int) = change(entries.filterIndexed { at, _ -> at != index })

    /** Puts back the slicers the platform finds installed, looked for again. */
    fun reset() {
        preferences[ENTRIES] = null
        entries = launcher?.builtIns.orEmpty()
    }

    /** Sends [file], a mesh in [slicer]'s form, to [slicer]. */
    suspend fun send(file: MeshFile, slicer: Slicer) =
        checkNotNull(launcher) { Language.spoken.nothingStartsSlicersHere() }.send(file, slicer.form, slicer)

    private fun change(next: List<Slicer>) {
        entries = next
        preferences[ENTRIES] = Json.encodeToString(
            JsonArray.serializer(),
            buildJsonArray {
                next.forEach { slicer ->
                    add(
                        buildJsonObject {
                            put(NAME, JsonPrimitive(slicer.name))
                            put(LAUNCH, JsonPrimitive(slicer.launch))
                            put(FORM, JsonPrimitive(slicer.form.name))
                        },
                    )
                }
            },
        )
    }

    private fun load(): List<Slicer> {
        val kept = preferences[ENTRIES] ?: return launcher?.builtIns.orEmpty()
        return runCatching {
            Json.parseToJsonElement(kept) as JsonArray
        }.getOrNull()?.mapNotNull { element ->
            val fields = element as? JsonObject ?: return@mapNotNull null
            val text = { key: String -> fields[key]?.jsonPrimitive?.content }
            val name = text(NAME) ?: return@mapNotNull null
            Slicer(name, text(LAUNCH).orEmpty(), MeshForm.entries.firstOrNull { it.name == text(FORM) } ?: MeshForm.THREE_MF)
        } ?: launcher?.builtIns.orEmpty()
    }

    private companion object {
        const val ENTRIES = "slicers.entries"
        const val CHOSEN = "slicers.chosen"
        const val NAME = "name"
        const val LAUNCH = "launch"
        const val FORM = "form"
        val NEW_NAME: String get() = Language.spoken.slicer()
    }
}

/** The app's mesh export settings, kept in [preferences], not in any document: what Export and Send to slicer mesh with. */
class MeshExporting(private val preferences: Preferences) {
    var settings: MeshSettings by mutableStateOf(load())
        private set

    fun change(next: MeshSettings) {
        settings = next
        preferences[KEY] = Json.encodeToString(MeshSettings.serializer(), next)
    }

    private fun load(): MeshSettings =
        preferences[KEY]?.let { kept -> runCatching { JSON.decodeFromString(MeshSettings.serializer(), kept) }.getOrNull() }
            ?: MeshSettings()

    private companion object {
        const val KEY = "export.mesh"
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
