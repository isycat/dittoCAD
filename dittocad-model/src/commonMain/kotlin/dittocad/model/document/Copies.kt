package dittocad.model.document

/**
 * [holds], elements and features as this part could hold them, each given an id of its own after this part's last, and
 * what they name of each other, an element, a feature, a body or a face named for one, naming the copies. Returns them
 * and the ids given, each old id to its new one. Nothing outside [holds] is renamed.
 */
fun Part.renumbered(holds: Part): Pair<Part, Map<String, String>> {
    val ids = holds.elements.withIndex().associate { (index, it) -> it.id.value to "E${nextElement + index}" } +
        holds.features.withIndex().associate { (index, it) -> it.id.value to "F${nextFeature + index}" }
    val text = ID.replace(DocumentFormat.encode(Document.of(holds))) { found ->
        val id = found.groupValues[1]
        "\"" + (ids[id] ?: id)
    }
    return DocumentFormat.decode(text).parts.single() to ids
}

/** This part with [pieces], renumbered by [renumbered], added: its next ids taken past theirs. */
fun Part.adding(pieces: Part): Part = copy(
    elements = elements + pieces.elements,
    features = features + pieces.features,
    nextElement = nextElement + pieces.elements.size,
    nextFeature = nextFeature + pieces.features.size,
)

// An element's or a feature's id where a string starts with it: the id itself, or a face or body named for it.
private val ID = Regex(""""([EF]\d+)(?=["./])""")
