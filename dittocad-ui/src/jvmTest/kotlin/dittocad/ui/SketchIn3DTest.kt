package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.sketchLinksOf
import dittocad.model.document.sketchWay
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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

    private val top get() = part.evaluation.solids.getValue(BodyId("F1")).faces.first { it.name == FaceName("F1.top") }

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
        part.view.camera = camera
        val before = part.view.camera
        assertFalse(workspace.runKeys("Ctrl+8"))
        assertTrue(workspace.runKeys("F"))
        val plane = checkNotNull(part.evaluation.sketches[checkNotNull(part.view.sketch.feature)]).frame
        assertEquals(part.view.camera.turnedTo(plane.z, plane.x), part.view.camera)
        assertTrue(workspace.runKeys("F"))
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
        val line = lineOf(sketch)
        assertEquals(corner, line.start, "joined to the plane's point, not a copy of it")
        assertEquals(listOf(line.id to SketchPlane.XY), ways(sketch), "linked along Z")
        // The plane's point moved by a size set on it, the line's foot goes with it and the line stays upright. Where a
        // point lies is only where solving starts, so the move is a size, as a person sets it, not an edit of that place.
        part.editSketch(sketch) { it.constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, checkNotNull(corner), "35 mm")) }
        val points = pointsInModel(part.evaluation.sketches[sketch])
        assertTrue(near(points.getValue(line.start), Vec3(35.0, 0.0, 0.0)), "$points")
        val end = points.getValue(line.end)
        assertTrue(abs(end.x - 35.0) < 1e-6 && abs(end.y) < 1e-6 && end.z > 0.0, "still upright: $end")
        assertTrue(part.evaluation.problems.isEmpty(), "${part.evaluation.problems}")
    }

    @Test
    fun anAxisTappedHoldsTheNextSegmentAndALengthTypedPlacesItThatFar() {
        val sketch = part.sketchIn3D()
        // The first point, in empty space, goes on the sketch's plane.
        pointer(sketch).click(pixel(Vec3(30.0, 5.0, 0.0)), adding = false)
        val first = checkNotNull(part.view.sketch.chainedFrom)
        val start = pointsInModel(part.evaluation.sketches[sketch]).getValue(first)
        assertTrue(abs(start.z) < 1e-6, "on the sketch's plane: $start")
        assertTrue(checkNotNull(sketchOf(part, sketch)).points.single { it.id == first }.z == null, "a flat point, as drawn on the plane")
        val off = pixel(Vec3(45.0, 25.0, 12.0))
        pointer(sketch).hover(off)
        assertTrue(part.typeSize('z'))
        assertEquals(Axis.Z, part.view.sketch.spaceLock)
        pointer(sketch).hover(off)
        assertEquals("Along Z", part.view.sketch.spaceAim?.on?.words, "the lock holds wherever the pointer is")
        "25".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val line = lineOf(sketch)
        assertEquals(listOf(line.id to SketchPlane.XY), ways(sketch), "linked along Z")
        assertIs<SketchConstraint.Distance>(checkNotNull(sketchOf(part, sketch)).constraints.last())
        val points = pointsInModel(part.evaluation.sketches[sketch])
        val rise = points.getValue(line.end) - points.getValue(line.start)
        assertTrue(near(rise, Vec3(0.0, 0.0, 25.0)), "25 up Z: $rise")
        assertNull(part.view.sketch.spaceLock, "the lock holds one segment")
    }

    @Test
    fun aFlatFacePickedToDrawOnTakesPointsOverNothingOntoItsPlaneLinkedThere() {
        val sketch = part.sketchIn3D()
        assertTrue(part.typeSize('p'))
        assertTrue(part.view.sketch.pickingPlane, "P asks for a face to draw on")
        val onTop = Vec3(3.0, 2.0, 10.0)
        pointer(sketch) { ModelHit.OnFace(onTop, FaceKey("F1", top)) }.click(pixel(onTop), adding = false)
        assertEquals(FaceName("F1.top"), part.view.sketch.spacePlane?.face, "the top picked, no point placed")
        assertTrue(checkNotNull(sketchOf(part, sketch)).points.isEmpty())
        // Past the block, over nothing: on the top's plane, not refused.
        val past = Vec3(40.0, 30.0, 10.0)
        pointer(sketch).hover(pixel(past))
        assertEquals("On the face's plane", part.view.sketch.spaceAim?.on?.words)
        pointer(sketch).click(pixel(past), adding = false)
        val point = checkNotNull(sketchOf(part, sketch)).points.single()
        val placed = pointsInModel(part.evaluation.sketches[sketch]).getValue(point.id)
        // Exactly on the plane; across it, where the pointer's pixel, a float, puts it.
        assertTrue(abs(placed.z - past.z) < 1e-9 && placed.distanceTo(past) < 1e-4, "on the top's plane where the pointer is: $placed")
        assertIs<Anchor.OnFace>(part.document.sketchLinksOf(part.active, sketch).single().to, "linked to the top's plane")
        // Past the top's edges, the spot of its plane holds as any spot on it does.
        assertEquals(emptyList(), part.evaluation.problems, "held there without a problem")
        assertTrue(part.typeSize('p'))
        assertNull(part.view.sketch.spacePlane, "P again draws in space again")
    }

    /** Whether [place] reads nothing but points of sketch [sketch]: each a point of it, or made between or square to such. */
    private fun readsOnlyPointsOf(place: Anchor, sketch: FeatureId): Boolean = when (place) {
        is Anchor.Sketched -> place.sketch == sketch
        is Anchor.Between -> place.ends.all { readsOnlyPointsOf(it, sketch) }
        is Anchor.Square -> place.places.all { readsOnlyPointsOf(it, sketch) }
        else -> false
    }

    @Test
    fun threeOfTheSketchsPointsPickedMakeAPlaneOnTheFlyLinkedToThemAndDrawnOn() {
        val sketch = part.sketchIn3D()
        val corners = listOf(Vec3(30.0, 0.0, 0.0), Vec3(30.0, 10.0, 0.0), Vec3(30.0, 0.0, 10.0))
        corners.forEach { at -> part.editSketch(sketch) { it.addingPoint(at.x, at.y, at.z.takeIf { z -> z != 0.0 }).first } }
        val before = part.part.features.size
        assertTrue(part.typeSize('p'))
        corners.forEach { pointer(sketch).click(pixel(it), adding = false) }
        assertEquals(before + 1, part.part.features.size, "a construction plane made: ${pointsInModel(part.evaluation.sketches[sketch])}")
        val plane = checkNotNull(part.view.sketch.spacePlane?.construction)
        assertIs<dittocad.model.document.ConstructionFeature>(part.part.feature(plane).definition)
        val held = part.document.snapLinks.filter { it.handle.of == dittocad.model.document.HandleOwner.Feature(plane) }
        assertTrue(held.isNotEmpty() && held.all { readsOnlyPointsOf(it.to, sketch) }, "held by the sketch's points alone: $held")
        // Listed right under the sketch, a step in, as its links read nothing but the sketch's points (decision 6).
        val rows = part.listRows(emptyMap(), emptyMap(), emptyMap()).filterIsInstance<ListRow.OfVolume>()
        val sketchRow = rows.indexOfFirst { it.id == sketch }
        assertEquals(plane, rows.getOrNull(sketchRow + 1)?.id, "right under the sketch: $rows")
        assertEquals(rows[sketchRow].depth + 1, rows[sketchRow + 1].depth, "a step in: $rows")
        // Over nothing, a point lands on the plane x = 30, its depth given by it.
        val off = Vec3(30.0, 20.0, 15.0)
        pointer(sketch).hover(pixel(off))
        assertEquals("On the plane", part.view.sketch.spaceAim?.on?.words)
        pointer(sketch).click(pixel(off), adding = false)
        val placed = checkNotNull(sketchOf(part, sketch)).points.last()
        assertNull(part.stopping, "the part evaluated with the plane through its points")
        val at = assertNotNull(pointsInModel(part.evaluation.sketches[sketch])[placed.id], "solved: $placed")
        assertTrue(abs(at.x - 30.0) < 1e-6, "on the plane: $at")
        assertEquals(emptyList(), part.evaluation.problems)
    }

    @Test
    fun thePointerSaysWhatTheNextPointLandsOnBeforeTheClick() {
        val sketch = part.sketchIn3D()
        val onTop = Vec3(3.0, 2.0, 10.0)
        var model: ModelHit? = ModelHit.OnFace(onTop, FaceKey("F1", top))
        pointer(sketch) { model }.hover(pixel(onTop))
        assertEquals("On face", part.view.sketch.spaceAim?.on?.words)
        model = ModelHit.OnVertex(onTop, "F1")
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
        val drawn = checkNotNull(sketchOf(part, sketch))
        assertTrue(drawn.curves.isEmpty() && drawn.points.size == 1, "nothing placed: $drawn")
        assertEquals(NOTHING_GIVES_DEPTH, part.view.announced?.name, "and says what to do")
        // A length typed gives it: that far toward the pointer.
        "20".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val line = lineOf(sketch)
        assertIs<SketchConstraint.Distance>(checkNotNull(sketchOf(part, sketch)).constraints.last())
        val points = pointsInModel(part.evaluation.sketches[sketch])
        assertTrue(abs(points.getValue(line.start).distanceTo(points.getValue(line.end)) - 20.0) < 1e-6)
    }

    private fun lineOf(sketch: FeatureId): SketchCurve.Line =
        checkNotNull(sketchOf(part, sketch)).curves.filterIsInstance<SketchCurve.Line>().single()

    // The sketch's lines linked along a way, each with the principal plane whose normal it runs along.
    private fun ways(sketch: FeatureId) = part.document.sketchLinksOf(part.active, sketch).mapNotNull { link ->
        link.handle.sketchWay?.let { line -> (link.to as? Anchor.OnPlane)?.let { line to it.plane } }
    }
}
