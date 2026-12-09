package dittocad.desktop

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Session
import dittocad.ui.open

/** The last format in which a feature acting on a composite's joined solid could be saved inside the composite. */
private const val BEFORE_AFTER_COMPOSITES = 127

/** The line of a file written that names its format's version. */
private val VERSION_LINE = Regex("""(?m)^(\s*"?version"?\s*:\s*)\d+""")

/**
 * A file from before format 128 opened: an L of a floor and a wall in a composite, a fillet where they meet and a chamfer
 * where the floor's end meets the wall, both saved inside the composite, where those edges are not there yet. Opened,
 * both stand after the composite and apply, the L one solid, nothing to save or undo.
 */
internal fun UiRun.compositeOldFile(): String? {
    val session = step("opening an old file with blends saved inside a composite") {
        val (start, tray) = Part().addingElement("tray")
        val part = start
            .adding("floor", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "2 mm"), element = tray).first
            .adding(
                "wall",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "2 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "2 mm")),
                element = tray,
            ).first
            .adding(
                "round",
                BlendFeature(listOf(EdgeReference(FaceReference("F1.top"), FaceReference("F2.side2"))), "1 mm"),
                element = tray,
            )
            .first
            .adding(
                "bevel",
                BlendFeature(listOf(EdgeReference(FaceReference("F1.side3"), FaceReference("F2.side2"))), "1 mm", BlendShape.CHAMFER),
                element = tray,
            ).first
        val current = DocumentFormat.encode(Document.of(part))
        val text = VERSION_LINE.replaceFirst(current, "$1$BEFORE_AFTER_COMPOSITES")
        if (text == current) fail("$name: the file written names no version to make old")
        Session(DocumentFormat.decode(text), "old composite").also { workspace.open(it) }
    }
    settled(session, "the old file opened")
    val placed = step("where the blends stand") { session.part.features.filter { it.definition is BlendFeature }.map { it.element } }
    return listOfNotNull(
        "the blends stand at $placed, not after the composite".takeIf { placed.any { it != null } },
        step("problems") { session.evaluation.problems.map { it.said.toString() } }.takeIf { it.isNotEmpty() }?.let { "problems: $it" },
        step("volumes") { session.evaluation.bodies.size }.takeIf { it != 1 }?.let { "$it volumes, not one solid" },
        "opening it left something to save".takeIf { step("dirty") { session.dirty } },
        "opening it left something to undo".takeIf { step("undo") { session.canUndo } },
    ).joinToString("; ").ifEmpty { null }
}
