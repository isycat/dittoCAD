package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * [holds], elements and features as this part could hold them, each given an id of its own after this part's last, and
 * what they name of each other, an element, a feature, a body or a face named for one, naming the copies: wherever a
 * name holds an id, as a face a fillet made holds those of the faces it lies between, `F2[F1.side0|F1.side1]`, and a
 * piece of a split face those of what split it (report 651). Returns them and the ids given, each old id to its new one.
 * Nothing outside [holds] is renamed.
 */
fun Part.renumbered(holds: Part): Pair<Part, Map<String, String>> {
    val ids = holds.elements.withIndex().associate { (index, it) -> it.id.value to "E${nextElement + index}" } +
        holds.features.withIndex().associate { (index, it) -> it.id.value to "F${nextFeature + index}" }
    val rename = { text: String -> ID.replace(text) { found -> ids[found.value] ?: found.value } }
    return DocumentFormat.decodeTree(renaming(DocumentFormat.treeOf(Document.of(holds)), rename) as JsonObject).parts.single() to ids
}

// Every text of [tree], keys too, as [rename] gives it: the ids a copy holds are in its texts, wherever they stand.
private fun renaming(tree: JsonElement, rename: (String) -> String): JsonElement = when (tree) {
    is JsonObject -> JsonObject(tree.entries.associate { (key, value) -> rename(key) to renaming(value, rename) })
    is JsonArray -> JsonArray(tree.map { renaming(it, rename) })
    is JsonPrimitive -> if (tree.isString) JsonPrimitive(rename(tree.content)) else tree
}

/** This part with [pieces], renumbered by [renumbered], added: its next ids taken past theirs. */
fun Part.adding(pieces: Part): Part = copy(
    elements = elements + pieces.elements,
    features = features + pieces.features,
    nextElement = nextElement + pieces.elements.size,
    nextFeature = nextFeature + pieces.features.size,
)

// An element's or a feature's id within a text, whole: the id itself, or a face or body named for it, at the start
// of the name or within it, after a mark that sets one name in another apart (Provenance.kt), as `[`, `|` and `.`.
private val ID = Regex("""(?:^|(?<=[\[|,~#.]))[EF]\d+(?=$|[./\[\]|,~#])""")
