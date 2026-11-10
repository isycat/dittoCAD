package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * [face] moved by [distance], as a feature added to [element], or to the part when that is null: an extension where it
 * moves out, a cut where it moves in, named so. The face alone moves, a piece a later feature split as much as a whole
 * face, and only on [body] where that is named, as for a face whose name a split left on several pieces. Returns the
 * part and the new feature's id.
 */
fun Part.pressingOrPulling(face: FaceName, distance: String, element: ElementId? = null, body: BodyId? = null): Pair<Part, FeatureId> {
    val definition = FeatureDefinition.FaceMove(FaceReference(face.value), distance, body)
    return adding(definition.word, definition, element = element)
}

/** Whether this face move cuts, the face pushed in: its distance is written negative. */
val FeatureDefinition.FaceMove.cuts: Boolean get() = distance.trimStart().startsWith("-")

/** What this face move is, in a word: an extension, or a cut. */
val FeatureDefinition.FaceMove.word: String get() = if (cuts) CUT else EXTENSION

/** How far this face move takes its face, out or in, written as a length never negative. */
val FeatureDefinition.FaceMove.length: String get() {
    val written = distance.trim()
    if (!written.startsWith("-")) return written
    val rest = written.drop(1).trim()
    return if (rest.startsWith("(") && rest.endsWith(")") && closesAtEnd(rest)) rest.substring(1, rest.length - 1).trim() else rest
}

/** This face move made a cut when [cut], else an extension, taking its face [length] out or in. */
fun FeatureDefinition.FaceMove.moving(cut: Boolean, length: String): FeatureDefinition.FaceMove = copy(
    distance = when {
        !cut -> length
        PLAIN.matches(length.trim()) -> "-${length.trim()}"
        else -> "-($length)"
    },
)

/**
 * [feature], a face move, made [definition]: renamed for what it now is where it still has the name it was given for
 * what it was, as an extension dragged back past where its face began becomes a cut.
 */
fun renamedFor(feature: Feature, definition: FeatureDefinition.FaceMove): Feature {
    val was = feature.definition as? FeatureDefinition.FaceMove
    val name = if (was != null && feature.name == was.word) definition.word else feature.name
    return feature.copy(name = name, definition = definition)
}

/** [this] feature made [definition]: a face move named anew for what it now is, an extension or a cut. */
fun Feature.made(definition: FeatureDefinition): Feature =
    if (definition is FeatureDefinition.FaceMove) renamedFor(this, definition) else copy(definition = definition)

/** Whether the bracket that opens [written] closes at its end, so the whole is one bracketed expression. */
private fun closesAtEnd(written: String): Boolean {
    var depth = 0
    written.forEachIndexed { index, char ->
        if (char == '(') depth++
        if (char == ')') depth--
        if (depth == 0 && index < written.lastIndex) return false
    }
    return true
}

/**
 * The face move that moves [face], on [body] where it names one: the face keeps its name as it moves, so dragging it
 * again changes that face move's distance rather than adding another; null for a face none moves.
 */
fun Part.faceMoving(face: FaceName, body: BodyId? = null): FeatureId? = features.lastOrNull { feature ->
    (feature.definition as? FeatureDefinition.FaceMove)?.let { it.face.value == face.value && it.body == body } == true
}?.id

private const val EXTENSION = "extension"
private const val CUT = "cut"

// A length written as a number and its unit alone, negated as it stands.
private val PLAIN = Regex("""[0-9.]+\s*[a-zA-Z]*""")
