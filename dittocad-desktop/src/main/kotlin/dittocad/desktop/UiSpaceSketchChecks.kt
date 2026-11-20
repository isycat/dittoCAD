package dittocad.desktop

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.ModelPlace
import dittocad.model.document.SketchFeature
import dittocad.model.document.SpaceConstraint
import dittocad.ui.SketchCommands
import dittocad.ui.SketchItem

internal const val SPACE_SKETCH_CHECK = "space-sketch"

/**
 * `space-sketch` (M3, 3D sketches): a new document's box, New 3D sketch run, the box's top clicked at its middle and then
 * the middle of a side in view: one line between two points, each held on the face it was clicked on, and the inspector
 * says 4 free. The line picked and Length clicked in the inspector: 3 free.
 */
internal fun UiRun.spaceSketch(): String {
    val (session, box) = boxDocument()
    if (!step("New 3D sketch") { workspace.runCommand(SketchCommands.NEW_SPACE_SKETCH) }) fail("$name: New 3D sketch is not offered")
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: New 3D sketch opened no sketch")
    fun space() = step("the sketch in space") { (session.part.feature(sketch).definition as SketchFeature).sketch.space }
        ?: fail("$name: New 3D sketch made a sketch not in space")
    val (top, side) = step("the middles of the box's top and of a side in view") {
        val body = bodyOf(session, box)
        val maker = box.creator.value
        val facing = session.view.camera.facing
        val top = body.faces.single { it.name == FaceName("$maker.top") }
        val side = body.faces.filter { it.name.value.startsWith("$maker.side") }
            .minBy { it.normalAt(middleOf(it)) dot facing }
        middleOf(top) to middleOf(side)
    }
    listOf("the top's middle" to top, "the side's middle" to side).forEach { (what, at) ->
        val pixel = pixelOf(session, at) ?: fail("$name: $what is out of view")
        clickAt(pixel, what)
    }
    if (!settles("the line drawn") { space().lines.size == 1 }) {
        fail("$name: two clicks on the box drew ${space().points.size} points and ${space().lines.size} lines")
    }
    val held = step("what holds the points") {
        space().constraints.filterIsInstance<SpaceConstraint.On>().filter { it.place is ModelPlace.Face }.map { it.point }.toSet()
    }
    if (held !=
        space().points.map { it.id }.toSet()
    ) {
        fail(
            "$name: the points at ${space().points} (clicked at $top and $side) are not each held on their face: ${space().constraints}",
        )
    }
    if (!settles("4 free said", INSPECTOR_WAIT_SECONDS) { FOUR_FREE in inspectorTexts() }) {
        fail("$name: the sketch's inspector says ${inspectorTexts()}, not $FOUR_FREE")
    }
    step("picking the line") { session.view.sketch.pick(SketchItem.Curve(space().lines.single().id), adding = false) }
    if (!settles("Length offered") { boundsOfText(INSPECTOR_PANEL, LENGTH) != null }) {
        fail("$name: the line picked is offered no $LENGTH: ${inspectorTexts()}")
    }
    clickAt(checkNotNull(step(LENGTH) { boundsOfText(INSPECTOR_PANEL, LENGTH) }).center, LENGTH)
    if (!settles("3 free said") { THREE_FREE in inspectorTexts() }) fail("$name: its length held, the inspector says ${inspectorTexts()}")
    return "a 3D sketch's line clicked from a box's top to a side, each point held on its face, said $FOUR_FREE; its " +
        "$LENGTH held, $THREE_FREE"
}

/** The middle of [face]'s corners. */
private fun middleOf(face: Face): Vec3 {
    val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size)
}

private const val FOUR_FREE = "4 free"
private const val THREE_FREE = "3 free"
private const val LENGTH = "Length"
