package dittocad.desktop

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.document.sketchLinksOf
import dittocad.model.document.sketchPoint
import dittocad.ui.SketchCommands
import dittocad.ui.newSketch

internal const val SPACE_SKETCH_CHECK = "space-sketch"

/**
 * `space-sketch` (M3, drawing in 3D): a new document's box, a new sketch and its 3D button, the box's top clicked at its
 * middle and then low on a side in view: one line between two free points, off the sketch's plane, each linked to the
 * spot on the face it was clicked on by an ordinary link, and the inspector says the sketch is fully defined.
 */
internal fun UiRun.spaceSketch(): String {
    val (session, box) = boxDocument()
    step("a new sketch") { session.newSketch() }
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: a new sketch opened no sketch")
    if (!step("3D") { workspace.runCommand(SketchCommands.DRAW_3D) }) fail("$name: 3D is not offered in the open sketch")
    settles("the view turned to show depth") { session.view.turning == null }
    fun drawn() = step("the sketch") { (session.part.feature(sketch).definition as SketchFeature).sketch }
    val (top, side) = step("the middles of the box's top and of a side in view") {
        val body = bodyOf(session, box)
        val maker = box.creator.value
        val facing = session.view.camera.facing
        val top = checkNotNull(body.faceOfName(FaceName("$maker.top")))
        val side = body.faces.filter { it.name.value.startsWith("$maker.side") }
            .minBy { it.normalAt(middleOf(it)) dot facing }
        // Halfway down from the side's middle to its foot: well inside the face, clear of the top's edge as the view
        // turned for 3D shows it.
        val low = side.edges.flatMap { listOf(it.startVertex.position.z, it.endVertex.position.z) }.min()
        middleOf(top) to middleOf(side).let { Vec3(it.x, it.y, (it.z + low) / 2) }
    }
    listOf("the top's middle" to top, "the side's middle" to side).forEach { (what, at) ->
        val pixel = pixelOf(session, at) ?: fail("$name: $what is out of view")
        clickAt(pixel, what)
    }
    if (!settles("the line drawn") { drawn().curves.filterIsInstance<SketchCurve.Line>().size == 1 }) {
        fail("$name: two clicks on the box drew ${drawn().points.size} points and ${drawn().curves.size} curves")
    }
    val free = step("the free points") { drawn().points.filter { it.free }.map { it.id }.toSet() }
    if (free.size != 2) fail("$name: the points clicked on the box are not both off the sketch's plane: ${drawn().points}")
    val linked = step("what links the points") {
        session.document.sketchLinksOf(session.active, sketch).filter {
            it.to is Anchor.OnFace
        }.mapNotNull { it.handle.sketchPoint }.toSet()
    }
    if (linked != free) {
        fail("$name: the points at ${drawn().points} (clicked at $top and $side) are not each linked to their face: $linked")
    }
    if (!settles("fully defined said", INSPECTOR_WAIT_SECONDS) { DEFINED in inspectorTexts() }) {
        fail("$name: the sketch's inspector says ${inspectorTexts()}, not $DEFINED")
    }
    return "a line drawn in 3D clicked from a box's top to a side, its two free points each linked to its face; $DEFINED"
}

/** The middle of [face]'s corners. */
private fun middleOf(face: Face): Vec3 {
    val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size)
}

private const val DEFINED = "Fully defined"
