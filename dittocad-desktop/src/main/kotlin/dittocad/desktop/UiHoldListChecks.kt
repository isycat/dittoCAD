package dittocad.desktop

import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.ui.SketchCommands
import dittocad.ui.change

internal const val HOLD_LIST_CHECK = "hold-list"

/**
 * `hold-list`: two circles one over the other inside a box, Loft waiting for its profiles and a press held over them:
 * the list names both sketches' regions and the box's flat faces there.
 */
internal fun UiRun.holdList(): String {
    val (session, _) = boxDocument()
    step("two circles, one over the other") {
        val part = HEIGHTS.fold(session.part) { part, height ->
            val (drawn, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(MIDDLE_X, MIDDLE_Y)
            val sketch = drawn.addingCurve { SketchCurve.Circle(it, centre, RADIUS) }.first
            part.adding("$DISC $height", SketchFeature(sketch)).first
        }
        session.change(part)
    }
    settled(session, "the circles drawn").takeIf { it.isNotEmpty() }?.let { fail("$name: the circles: ${it.joinToString("; ")}") }
    framedWhole()
    if (!step("Loft with nothing picked") { workspace.runCommand(SketchCommands.LOFT) }) fail("$name: Loft is not offered")
    val at = pixelOf(session, Vec3(MIDDLE_X, MIDDLE_Y, HEIGHTS.average())) ?: fail("$name: the circles are out of view")
    var listed = emptyList<String>()
    var faces = 0
    clickAt(at, "the circles, held", dragTo = at, held = {
        settles("the list under the press") { session.view.through != null }
        step("what the list offers") {
            listed = session.view.through?.listed.orEmpty().map { it.name }
            faces = session.view.through?.picks.orEmpty().size
        }
    })
    HEIGHTS.forEach { height ->
        if (listed.none {
                "$DISC $height" in it
            }
        ) {
            fail("$name: a press held over both circles lists $listed and $faces faces, not \"$DISC $height\"")
        }
    }
    if (faces == 0) fail("$name: a press held over a box's flat faces lists none of them for Loft, only $listed")
    pictured("the list open")
    return "a press held over two circles in a box, Loft waiting, listed ${listed.joinToString()} and $faces faces"
}

private const val DISC = "Disc"
private const val MIDDLE_X = 30.0
private const val MIDDLE_Y = 20.0
private const val RADIUS = 12.0
private val HEIGHTS = listOf(5, 15)
