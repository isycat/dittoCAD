package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SpaceConstraint
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drawing in 3D is a mode of the one sketch: its 3D button draws lines off the plane in any sketch, from the sketch's own
 * points, the model's corners, edges and faces, and along X, Y or Z, each shown before the click, at a length typed.
 */
class SketchIn3DTest {
    private val part =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")).first, "bracket")
    private val workspace = Workspace(part)

    // Looking down at the block from above and to the side.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 3, PI / 4)
    private val size = 800 to 600

    private fun pixel(at: Vec3): Offset = camera.project(at, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun pointer(sketch: FeatureId, model: () -> ModelHit? = { null }) =
        SketchPointer(part, sketch, camera, size, reach = 8f) { model() }

    private val top get() = part.evaluation.bodies.getValue(BodyId("F1")).faces.first { it.name == FaceName("F1.top") }

    private fun near(a: Vec3, b: Vec3) = a.distanceTo(b) < 1e-6

    @Test
    fun theSketchsOwn3DButtonDrawsOffThePlaneAndNoSeparate3DSketchIsOffered() {
        assertTrue(workspace.commands.none { it.title.contains("3D sketch") }, "one Sketch button, no New 3D sketch")
        part.newSketch()
        assertTrue(workspace.runCommand(SketchCommands.DRAW_3D))
        assertTrue(part.view.sketch.threeD)
        assertEquals(SketchTool.LINE, part.view.sketch.tool)
        // Pressed while the view still turns to the new sketch's plane, it turns to show depth instead.
        val plane0 = checkNotNull(part.evaluation.sketches[checkNotNull(part.view.sketch.feature)]).frame
        assertTrue(part.view.turning != null && part.view.turning != plane0.z, "turning to show depth: ${part.view.turning}")
        // A rectangle, a circle or any other drawing tool draws on the sketch's plane.
        part.view.sketch.choose(SketchTool.RECTANGLE)
        assertFalse(part.view.sketch.threeD)
        assertTrue(workspace.runCommand(SketchCommands.DRAW_3D))
        assertTrue(workspace.runCommand(SketchCommands.DRAW_3D))
        assertFalse(part.view.sketch.threeD, "the button turns 3D off again")
        // Back on the plane, the view turns to look straight at the sketch's own plane.
        val plane = checkNotNull(part.evaluation.sketches[checkNotNull(part.view.sketch.feature)]).frame
        assertEquals(plane.z, part.view.turning)
    }

    @Test
    fun oneKeyLooksSquareAtTheSketchsPlaneAndAgainGoesBack() {
        part.newSketch()
        val before = part.view.camera
        assertTrue(workspace.runKeys("Ctrl+8"))
        val plane = checkNotNull(part.evaluation.sketches[checkNotNull(part.view.sketch.feature)]).frame
        assertEquals(plane.z, part.view.turning)
        assertTrue(workspace.runKeys("Ctrl+8"))
        assertEquals(before, part.view.camera, "back to the view it had")
    }

    @Test
    fun aLineRisesAlongZFromAPointOfTheSketchsPlaneAndFollowsIt() {
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        var corner: dittocad.model.document.SketchPointId? = null
        part.editSketch(sketch) { it.addingPoint(30.0, 0.0).also { (_, id) -> corner = id }.first }
        part.view.sketch.toggleThreeD()
        pointer(sketch).click(pixel(Vec3(30.0, 0.0, 0.0)), adding = false)
        assertEquals(corner, part.view.sketch.chainedFrom, "the line starts on the plane's point")
        pointer(sketch).hover(pixel(Vec3(30.0, 0.0, 15.0)))
        val aim = checkNotNull(part.view.sketch.spaceAim) { "where the next point lands shows before the click" }
        assertEquals("Along Z", aim.on.words)
        pointer(sketch).click(pixel(Vec3(30.0, 0.0, 15.0)), adding = false)
        val space = checkNotNull(spaceOf(part, sketch))
        val line = space.lines.single()
        assertEquals(corner, line.start, "joined to the plane's point, not a copy of it")
        assertEquals(listOf<SpaceConstraint>(SpaceConstraint.Along(line.id, ModelPlace.OfAxis(Axis.Z))), space.constraints)
        // The plane's point moved, the line's foot goes with it and the line stays upright.
        part.editSketch(sketch) { drawn ->
            drawn.copy(points = drawn.points.map { if (it.id == corner) SketchPoint(it.id, 35.0, 0.0) else it })
        }
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        assertTrue(near(solved.points.getValue(line.start), Vec3(35.0, 0.0, 0.0)), "${solved.points}")
        val end = solved.points.getValue(line.end)
        assertTrue(abs(end.x - 35.0) < 1e-6 && abs(end.y) < 1e-6 && end.z > 0.0, "still upright: $end")
        assertTrue(solved.problems.isEmpty(), "${solved.problems}")
    }

    @Test
    fun anAxisTappedHoldsTheNextSegmentAndALengthTypedPlacesItThatFar() {
        val sketch = part.sketchIn3D()
        // The first point, in empty space, goes on the sketch's plane.
        pointer(sketch).click(pixel(Vec3(30.0, 5.0, 0.0)), adding = false)
        val start = checkNotNull(part.evaluation.spaceSketches[sketch]).points.getValue(checkNotNull(part.view.sketch.chainedFrom))
        assertTrue(abs(start.z) < 1e-6, "on the sketch's plane: $start")
        val off = pixel(Vec3(45.0, 25.0, 12.0))
        pointer(sketch).hover(off)
        assertTrue(part.typeSize('z'))
        assertEquals(Axis.Z, part.view.sketch.spaceLock)
        pointer(sketch).hover(off)
        assertEquals("Along Z", part.view.sketch.spaceAim?.on?.words, "the lock holds wherever the pointer is")
        "25".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val space = checkNotNull(spaceOf(part, sketch))
        val line = space.lines.single()
        assertTrue(SpaceConstraint.Along(line.id, ModelPlace.OfAxis(Axis.Z)) in space.constraints)
        assertIs<SpaceConstraint.Length>(space.constraints.last())
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        val rise = solved.points.getValue(line.end) - solved.points.getValue(line.start)
        assertTrue(near(rise, Vec3(0.0, 0.0, 25.0)), "25 up Z: $rise")
        assertNull(part.view.sketch.spaceLock, "the lock holds one segment")
    }

    @Test
    fun thePointerSaysWhatTheNextPointLandsOnBeforeTheClick() {
        val sketch = part.sketchIn3D()
        val onTop = Vec3(3.0, 2.0, 10.0)
        var model: ModelHit? = ModelHit.OnFace(onTop, FaceKey("F1", top))
        pointer(sketch) { model }.hover(pixel(onTop))
        assertEquals("On face", part.view.sketch.spaceAim?.on?.words)
        model = ModelHit.OnVertex(onTop)
        pointer(sketch) { model }.hover(pixel(onTop))
        assertEquals("On corner", part.view.sketch.spaceAim?.on?.words)
    }

    @Test
    fun aPointOfThePlaneHiddenUnderAFaceIsNotSnappedThroughIt() {
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        part.editSketch(sketch) { it.addingPoint(5.0, 5.0).first }
        part.view.sketch.toggleThreeD()
        val at = pixel(Vec3(5.0, 5.0, 0.0))
        // The top face is between the eye and the point: the pointer is on the face there.
        val ray = camera.ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        val onFace = ray.origin + ray.direction * ((10.0 - ray.origin.z) / ray.direction.z)
        pointer(sketch) { ModelHit.OnFace(onFace, FaceKey("F1", top)) }.hover(at)
        assertEquals("On face", part.view.sketch.spaceAim?.on?.words)
    }

    @Test
    fun aClickInEmptySpaceWithNothingToGiveItsDepthPlacesNothingAndSaysWhatToDo() {
        val sketch = part.sketchIn3D()
        val onTop = Vec3(3.0, 2.0, 10.0)
        pointer(sketch) { ModelHit.OnFace(onTop, FaceKey("F1", top)) }.click(pixel(onTop), adding = false)
        // Off every axis through the last point, over nothing.
        val empty = pixel(Vec3(15.0, 14.0, 22.0))
        pointer(sketch).hover(empty)
        assertEquals(SpaceSnap.Free, part.view.sketch.spaceAim?.on, "shown as landing on nothing before the click")
        pointer(sketch).click(empty, adding = false)
        val space = checkNotNull(spaceOf(part, sketch))
        assertTrue(space.lines.isEmpty() && space.points.size == 1, "nothing placed: $space")
        assertEquals(NOTHING_GIVES_DEPTH, part.view.announced?.name, "and says what to do")
        // A length typed gives it: that far toward the pointer.
        "20".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val line = checkNotNull(spaceOf(part, sketch)).lines.single()
        assertIs<SpaceConstraint.Length>(checkNotNull(spaceOf(part, sketch)).constraints.last())
        val solved = part.evaluation.spaceSketches.getValue(sketch)
        assertTrue(abs(solved.points.getValue(line.start).distanceTo(solved.points.getValue(line.end)) - 20.0) < 1e-6)
    }
}
