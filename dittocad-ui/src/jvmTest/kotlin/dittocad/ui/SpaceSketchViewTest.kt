package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.spaceConstrained
import dittocad.viewport.Camera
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
        val sketch = part.newSpaceSketch()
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
        val held = assertIs<SpaceConstraint.On>(space.constraints.single())
        assertIs<ModelPlace.Face>(held.place)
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
    fun aPickedLineIsHeldAlongZAndSizedFromTheInspectorsOffers() {
        val sketch = part.newSpaceSketch()
        var model: ModelHit? = ModelHit.OnFace(Vec3(3.0, 2.0, 10.0), FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(Vec3(3.0, 2.0, 10.0)), adding = false)
        model = null
        pointer().click(pixel(Vec3(5.0, 1.0, 25.0)), adding = false)
        val line = checkNotNull(spaceOf(part, sketch)).lines.single().id
        val before = part.evaluation.spaceSketches.getValue(sketch).freedom
        fun offer(title: String) = spaceOffers(
            checkNotNull(spaceOf(part, sketch)),
            part.evaluation.spaceSketches.getValue(sketch),
            listOf(SketchItem.Curve(line)),
        ).first { it.title == title }.constraint
        part.editSketch(sketch) { it.spaceConstrained(offer("Along Z")) }
        part.editSketch(sketch) { it.spaceConstrained(offer("Length")) }
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        assertEquals(before - 3, solved.freedom, "up Z takes two ways, its length one")
        val (a, b) = checkNotNull(spaceOf(part, sketch)).lines.single().let {
            solved.points.getValue(it.start) to
                solved.points.getValue(it.end)
        }
        assertTrue(abs(a.x - b.x) < 1e-6 && abs(a.y - b.y) < 1e-6 && b.z > a.z, "straight up: $a to $b")
        assertEquals("${solved.freedom} free", spaceFreedomText(solved))
    }
}
