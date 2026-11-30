package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.spaceConstrained
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A sketch drawn in space about the model: lines from point to point, each point held to the face it was clicked on. */
class SpaceSketchViewTest {
    private val part =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")).first, "bracket")
    private val workspace = Workspace(part)

    // Looking down at the block from above and to the side.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 3, PI / 4)
    private val size = 800 to 600

    private fun pixel(at: Vec3): Offset = camera.project(at, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private val top get() = part.evaluation.bodies.getValue(BodyId("F1")).faces.first { it.name == FaceName("F1.top") }

    @Test
    fun aLineFromTheTopFaceOutIntoSpace() {
        val sketch = part.sketchIn3D()
        assertEquals(SketchTool.LINE, part.view.sketch.tool)
        val onTop = Vec3(3.0, 2.0, 10.0)
        var model: ModelHit? = ModelHit.OnFace(onTop, FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(onTop), adding = false)
        model = null
        pointer().click(pixel(Vec3(3.0, 2.0, 30.0)), adding = false)
        val space = checkNotNull(spaceOf(part, sketch))
        assertEquals(2, space.points.size)
        assertEquals(1, space.lines.size, "the two clicks joined")
        val held = assertIs<SpaceConstraint.On>(space.constraints.first())
        assertIs<ModelPlace.Face>(held.place)
        // Straight up from the face, the line ran along Z and is held so.
        assertEquals(SpaceConstraint.Along(space.lines.single().id, ModelPlace.OfAxis(Axis.Z)), space.constraints[1])
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        assertTrue(abs(solved.points.getValue(held.point).z - 10.0) < 1e-6, "on the top face")
        assertTrue(solved.problems.isEmpty(), "${solved.problems}")

        // Escape ends the line; the selection tool picks it.
        workspace.runKeys("Escape")
        assertNull(part.view.sketch.chainedFrom)
        part.view.sketch.use(SketchTool.SELECT)
        val (a, b) = space.lines.single().let { solved.points.getValue(it.start) to solved.points.getValue(it.end) }
        pointer().click(pixel((a + b) * 0.5), adding = false)
        assertEquals(listOf<SketchItem>(SketchItem.Curve(space.lines.single().id)), part.view.sketch.picked)
    }

    @Test
    fun aPointOnAFreeFormEdgeIsFixedWhereItWasClicked() {
        // An edge neither straight nor round cannot hold a point along itself: the point is fixed, and nothing fails.
        val sketch = part.sketchIn3D()
        val straight = top.loops.first().coedges.first().edge
        val (from, to) = straight.startVertex.position to straight.endVertex.position
        val bent = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, (from + to) * 0.5 + Vec3(0.0, 0.0, 1.0), to))
        val edge = Edge(bent, 0.0, 1.0, straight.startVertex, straight.endVertex)
        val at = bent.point(0.5)
        SketchPointer(part, sketch, camera, size, reach = 8f) { ModelHit.OnEdge(at, EdgeKey("F1", edge, emptySet())) }
            .click(pixel(at), adding = false)
        val space = checkNotNull(spaceOf(part, sketch))
        assertIs<SpaceConstraint.Fixed>(space.constraints.single())
        assertTrue(part.evaluation.spaceSketches.getValue(sketch).problems.isEmpty())
    }

    @Test
    fun aPickedLineIsHeldAlongZFromTheInspectorsOffers() {
        val sketch = part.sketchIn3D()
        var model: ModelHit? = ModelHit.OnFace(Vec3(3.0, 2.0, 10.0), FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(Vec3(3.0, 2.0, 10.0)), adding = false)
        model = null
        // Out in space, its depth given by a length typed.
        pointer().hover(pixel(Vec3(14.0, 1.0, 25.0)))
        "20".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val line = checkNotNull(spaceOf(part, sketch)).lines.single().id
        val before = part.evaluation.spaceSketches.getValue(sketch).freedom
        fun offer(title: String) = spaceOffers(
            checkNotNull(spaceOf(part, sketch)),
            part.evaluation.spaceSketches.getValue(sketch),
            listOf(SketchItem.Curve(line)),
        ).first { it.title == title }.constraint
        part.editSketch(sketch) { it.spaceConstrained(offer("Along Z")) }
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        assertEquals(before - 2, solved.freedom, "up Z takes two ways; its length was typed")
        val (a, b) = checkNotNull(spaceOf(part, sketch)).lines.single().let {
            solved.points.getValue(it.start) to
                solved.points.getValue(it.end)
        }
        assertTrue(abs(a.x - b.x) < 1e-6 && abs(a.y - b.y) < 1e-6 && b.z > a.z, "straight up: $a to $b")
        assertEquals("${solved.freedom} free", spaceFreedomText(solved))
    }

    @Test
    fun aPointOnTheTopFaceIsDraggedAboutItLiveAndUndoneAsOne() {
        val sketch = part.sketchIn3D()
        var model: ModelHit? = ModelHit.OnFace(Vec3(3.0, 2.0, 10.0), FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(Vec3(3.0, 2.0, 10.0)), adding = false)
        // Off every axis through the foot, so nothing holds the line's direction, and on the top's plane too, so the
        // foot moves alone.
        model = ModelHit.OnFace(Vec3(15.0, 14.0, 10.0), FaceKey("F1", top))
        pointer().click(pixel(Vec3(15.0, 14.0, 10.0)), adding = false)
        model = null
        assertTrue(checkNotNull(spaceOf(part, sketch)).constraints.none { it is SpaceConstraint.Along }, "held along no axis")
        workspace.runKeys("Escape")
        part.view.sketch.use(SketchTool.SELECT)
        val foot = checkNotNull(spaceOf(part, sketch)).constraints.filterIsInstance<SpaceConstraint.On>().first().point
        val before = checkNotNull(spaceOf(part, sketch))
        model = ModelHit.OnFace(Vec3(3.0, 2.0, 10.0), FaceKey("F1", top))
        assertTrue(pointer().grab(pixel(Vec3(3.0, 2.0, 10.0))), "the foot can move, so it is grabbed")
        repeat(4) { step -> pointer().dragTo(pixel(Vec3(3.0 + 2.0 * (step + 1), 2.0, 10.0))) }
        val moved = part.evaluation.spaceSketches.getValue(sketch).points.getValue(foot)
        assertTrue(abs(moved.z - 10.0) < 1e-6, "still on the top: $moved")
        assertTrue(abs(moved.x - 11.0) < 1e-3 && abs(moved.y - 2.0) < 1e-3, "followed the pointer across the face: $moved")
        pointer().drop()
        assertNull(part.view.sketch.spaceDragged)
        part.undo()
        assertEquals(before.constraints, checkNotNull(spaceOf(part, sketch)).constraints)
        val back = part.evaluation.spaceSketches.getValue(sketch).points.getValue(foot)
        assertTrue(abs(back.x - 3.0) < 1e-6, "one undo puts it back: $back")
    }
}

/** A new sketch on the XY plane, open, drawing in 3D with the Line tool, as the sketch's 3D button leaves it. */
internal fun Session.sketchIn3D(): dittocad.model.document.FeatureId {
    newSketch()
    view.sketch.toggleThreeD()
    return checkNotNull(view.sketch.feature)
}
