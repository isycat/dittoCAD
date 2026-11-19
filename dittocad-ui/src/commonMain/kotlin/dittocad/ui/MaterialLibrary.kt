package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.PartId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A material kept under a [name] of the user's own, its [key] its own for as long as it is kept, whatever it is named:
 * its command, and the keys given to it, follow it through a rename.
 */
data class SavedMaterial(val name: String, val material: Material, val key: Int)

/**
 * The materials the user saved, by name, in [preferences]: the app's own, kept between runs and shared by every document,
 * as many as the user saves. A document keeps only the values of each material it uses, never the library; picking one
 * from the library sets those values as setting them by hand does. Each has a command of its own ([commands]).
 */
class MaterialLibrary(private val preferences: Preferences) {
    /** The materials saved, in the order they were saved. */
    var saved: List<SavedMaterial> by mutableStateOf(load())
        private set

    /** A command for each material saved, made again only when a material is saved, renamed or deleted. */
    var commands: List<Command> by mutableStateOf(saved.map(::commandFor))
        private set

    /** Saves [material] as [name], in place of one of that name; false where the name is blank. */
    fun save(name: String, material: Material): Boolean {
        val named = name.trim().takeIf { it.isNotEmpty() } ?: return false
        val at = saved.indexOfFirst { it.name == named }
        keep(
            if (at < 0) {
                saved + SavedMaterial(named, material, (saved.maxOfOrNull { it.key } ?: 0) + 1)
            } else {
                saved.mapIndexed { i, kept -> if (i == at) kept.copy(material = material) else kept }
            },
        )
        return true
    }

    /** Names the material called [from] [to]; false where [to] is blank or another already has it. */
    fun rename(from: String, to: String): Boolean {
        val named = to.trim().takeIf { it.isNotEmpty() && saved.none { saved -> saved.name == it && it != from } } ?: return false
        keep(saved.map { if (it.name == from) it.copy(name = named) else it })
        return true
    }

    /** Takes the material called [name] out of the library. */
    fun delete(name: String) = keep(saved.filterNot { it.name == name })

    /** The materials whose names hold [typed], ignoring case; all of them where nothing is typed. */
    fun filtered(typed: String): List<SavedMaterial> = typed.trim().let { text ->
        if (text.isEmpty()) saved else saved.filter { it.name.contains(text, ignoreCase = true) }
    }

    private fun keep(next: List<SavedMaterial>) {
        val named = next.map { it.key to it.name } != saved.map { it.key to it.name }
        saved = next
        if (named) commands = next.map(::commandFor)
        preferences[KEY] = JsonArray(
            next.map { kept ->
                buildJsonObject {
                    put(NAME, JsonPrimitive(kept.name))
                    put(KEY_OF, JsonPrimitive(kept.key))
                    put(MATERIAL_KEY, Json.encodeToJsonElement(Material.serializer(), kept.material))
                }
            },
        ).toString()
    }

    private fun load(): List<SavedMaterial> = preferences[KEY]?.let { text ->
        runCatching {
            Json.parseToJsonElement(text).jsonArray.mapIndexedNotNull { i, entry ->
                val kept = entry.jsonObject
                val name = kept[NAME]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                val material = kept[MATERIAL_KEY]?.let { Json.decodeFromJsonElement(Material.serializer(), it) }
                    ?: return@mapIndexedNotNull null
                SavedMaterial(name, material, kept[KEY_OF]?.jsonPrimitive?.intOrNull ?: (i + 1))
            }
        }.getOrNull()
    }.orEmpty()

    /** The command that puts [saved] on every volume and part picked, as one edit, found by Ctrl+Space and given keys. */
    private fun commandFor(saved: SavedMaterial) = Command(
        commandOf(saved.key),
        "Material: ${saved.name}",
        Commands.EDIT,
        Icons.Outlined.Palette,
        available = { workspace -> workspace.front?.materialTargets() != null },
    ) { workspace -> this.saved.firstOrNull { it.key == saved.key }?.let { workspace.session.applyMaterial(it.material) } }

    companion object {
        private const val KEY = "materials.library"
        private const val NAME = "name"
        private const val KEY_OF = "key"
        private const val MATERIAL_KEY = "material"

        /** The command that puts the saved material keyed [key] on what is picked. */
        fun commandOf(key: Int) = "material.saved.$key"
    }
}

/** The library of saved materials, for what sets a material to offer them. */
internal val LocalMaterials = compositionLocalOf<MaterialLibrary?> { null }

/** The volumes, by what made them, and the parts picked, which a material goes on; null where there are none. */
internal fun Session.materialTargets(): Pair<List<FeatureId>, List<PartId>>? {
    val picked = view.selection.let { if (it is Selection.Rows) it.rows else listOf(it) }
    val parts = picked.filterIsInstance<Selection.Part>().map { it.id }
    val makers = evaluation.bodies.keys.map { it.creator }.toSet()
    val volumes = picked.flatMap { pick ->
        when (pick) {
            is Selection.Body -> listOf(pick.id.creator)
            is Selection.Bodies -> pick.ids.map { it.creator }
            is Selection.Feature -> listOf(pick.id).filter { it in makers }
            else -> emptyList()
        }
    }.distinct()
    return (volumes to parts).takeIf { volumes.isNotEmpty() || parts.isNotEmpty() }
}

/** Puts [material] on every volume and part picked, as one edit; whether anything was picked to take it. */
internal fun Session.applyMaterial(material: Material): Boolean {
    val (volumes, parts) = materialTargets() ?: return false
    val withParts = parts.fold(document) { next, part -> withPartMaterial(next, part, material) }
    val next = if (volumes.isEmpty()) {
        withParts
    } else {
        withParts.updatingPart(active) { part ->
            volumes.fold(part) { into, volume -> into.updating(volume) { it.copy(material = material) } }
        }
    }
    changeDocument(next)
    return true
}
