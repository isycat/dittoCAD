package dittocad.desktop

import dittocad.kernel.blend.BlendCorner
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.ui.Selection
import dittocad.ui.change

internal const val CORNER_CHOICE_CHECK = "corner-choice"

/**
 * `corner-choice`: a box's uprights rounded 3 mm and its top's rim 5 mm, the rim picked and Even clicked in its
 * inspector: the solid changes with the choice, and one undo takes it back.
 */
internal fun UiRun.cornerChoice(): String {
    val (session, box) = boxDocument()
    val rim = step("the uprights rounded, then the top's rim") {
        val maker = box.creator.value
        val uprights = (0 until SIDES).map {
            EdgeReference(FaceReference("$maker.side$it"), FaceReference("$maker.side${(it + 1) % SIDES}"))
        }
        val rounded = session.part.adding("Uprights", BlendFeature(uprights, "3 mm")).first
        val (part, id) = rounded.adding("Rim", BlendFeature(emptyList(), "5 mm", faces = listOf(FaceReference("$maker.top"))))
        session.change(part)
        session.view.select(Selection.Feature(id))
        id
    }
    settled(session, "the rim made").takeIf { it.isNotEmpty() }?.let { fail("$name: the rim: ${it.joinToString("; ")}") }
    fun corner() = step("the corners") { (session.part.feature(rim).definition as BlendFeature).corner }
    if (corner() != BlendCorner.TOOL_ACCURATE) fail("$name: a new rim starts at ${corner()}")
    pictured("tool-accurate corners")
    var last: Any? = null
    settles("$EVEN offered, standing still") {
        val now = boundsOfText(INSPECTOR_PANEL, EVEN)
        (now != null && now == last).also { last = now }
    }
    val even = step(EVEN) { boundsOfText(INSPECTOR_PANEL, EVEN) }
        ?: fail("$name: the fillet offers no $EVEN, its inspector shows ${inspectorTexts()}")
    clickAt(even.center, EVEN)
    settled(session, "even corners").takeIf { it.isNotEmpty() }?.let { fail("$name: even corners: ${it.joinToString("; ")}") }
    if (corner() != BlendCorner.EVEN) fail("$name: $EVEN clicked left the corners ${corner()}")
    pictured("even corners")
    step("undoing the choice") { session.undo() }
    if (corner() != BlendCorner.TOOL_ACCURATE) fail("$name: one undo left the corners ${corner()}")
    step("redoing the choice") { session.redo() }
    settled(session, "even corners again")
    return "a 5 mm rim over 3 mm uprights set to $EVEN in its inspector, one undo took it back"
}

private const val EVEN = "Even"
private const val SIDES = 4
