package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A sketch drawn, constrained and swept through the viewport's pointer and the commands, as a user does it. */
class SketchingTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    @Test
    fun aRectangleDrawnFromTheOriginAndDimensionedIsFullyDefinedAndSweepsIntoABody() {
        assertTrue(workspace.runCommand(SketchCommands.NEW_SKETCH))
        assertTrue(part.view.sketch.placing, "with nothing picked, the new sketch waits for its place")
        val aim = Aim(part.scene, Picking(part.scene), camera, size, 8f)
        val place = placeAt(aim, pixel(5.0, 5.0), Datums(emptyMap(), DatumReach.of(part))) { true }
        assertEquals(SketchPlace.OnPlane(OriginPlane.XY), place, "looking down, the pointer is over the XY plane")
        part.newSketchAt(checkNotNull(place))
        assertEquals(sketch, part.view.sketch.feature, "the new sketch opens")
        assertEquals(false, part.view.sketch.placing)
        assertEquals(Vec3.Z, part.view.turning, "facing its plane")
        assertTrue(workspace.runKeys("R"))
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        val drawn = definition()
        assertEquals(4, drawn.curves.size)
        assertTrue(
            drawn.curves.filterIsInstance<SketchCurve.Line>().any {
                it.start == SketchPointId.ORIGIN
            },
            "its first corner is the origin itself",
        )
        assertEquals(2, solved().freedom.count, "level and upright sides from a corner on the origin: its width and height are free")

        assertTrue(workspace.runKeys("S"))
        pointer().click(pixel(15.0, 0.0), adding = false)
        assertTrue(workspace.runKeys("D"), "a dimension for the picked side")
        assertEquals(sizeKey(drawn.constraints.size), part.view.editingSize)
        part.view.editingSize = null
        pointer().click(pixel(30.0, 10.0), adding = false)
        assertTrue(workspace.runKeys("D"))
        assertEquals(sizeKey(drawn.constraints.size + 1), part.view.editingSize)
        part.view.editingSize = null
        assertEquals(listOf("30 mm", "20 mm"), definition().constraints.filterIsInstance<SketchConstraint.Distance>().map { it.value })
        assertEquals(0, solved().freedom.count, "fully defined")
        val area = rectangleArea(drawn)

        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        part.typeDepth()
        val body = part.evaluation.solids.getValue(BodyId("F2"))
        assertEquals(area * 10.0, MassProperties.of(body).volume, 1e-6, "30 by 20, 10 deep")
        assertEquals(null, part.view.sketch.feature, "extruding finishes the sketch")
    }

    private fun rectangleArea(drawn: SketchDefinition): Double {
        val points = solved().geometry.points
        val lines = drawn.curves.filterIsInstance<SketchCurve.Line>()
        val sides = lines.map { points.getValue(it.end) - points.getValue(it.start) }
        // The solver measures lengths in millimetres and right angles by their cosine.
        val precision = 1e-9
        assertEquals(30.0, sides.first().length, precision)
        assertEquals(20.0, sides[1].length, precision)
        assertEquals(0.0, sides.first().y, precision)
        (sides + sides.first()).zipWithNext().forEach { (a, b) ->
            assertEquals(0.0, (a dot b) / (a.length * b.length), precision)
            assertTrue((a cross b) > 0.0)
        }
        return lines.sumOf { points.getValue(it.start) cross points.getValue(it.end) } / 2.0
    }

    @Test
    fun aChainOfLinesClosedOnItsFirstPointBoundsARegionAndEndsTheChain() {
        part.newSketch()
        workspace.runKeys("L")
        listOf(0.0 to 0.0, 40.0 to 0.0, 20.0 to 30.0, 0.0 to 0.0).forEach { (x, y) -> pointer().click(pixel(x, y), adding = false) }
        assertEquals(3, definition().curves.size)
        assertEquals(emptyList(), part.view.sketch.placed, "closing on the first point ends the chain")
        val regions = solved().regions
        assertTrue(regions is dittocad.kernel.diagnostics.Outcome.Done && regions.value.size == 1, "$regions")
        assertTrue(definition().constraints.any { it is SketchConstraint.Horizontal }, "the level side is held level")
    }

    @Test
    fun aFreePointDraggedStaysWhereItIsLetGoAndADefinedOneCannotBeGrabbed() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(20.0, 7.0), adding = false)
        workspace.runKeys("Escape")
        workspace.runKeys("S")
        val end = definition().points.single().id
        assertTrue(pointer().grab(pixel(20.0, 7.0)))
        pointer().dragTo(pixel(25.0, 12.0))
        pointer().drop()
        val moved = solved().geometry.points.getValue(end)
        assertTrue(moved.distanceTo(Vec2(25.0, 12.0)) < 0.5, "$moved")
        assertTrue(!pointer().grab(pixel(0.0, 0.0)), "the origin stays put")
    }

    @Test
    fun aNewSketchWithAFlatFacePickedIsDrawnOnThatFace() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(top)
        val workspace = Workspace(sample)
        assertTrue(workspace.selectionActions().any { it.id == SketchCommands.SKETCH_ON }, "the picked face offers a sketch on it")
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        val sketch = sample.part.features.last()
        assertEquals("F1.top", (sketch.definition as SketchFeature).sketch.faceLink?.made, "linked to the face it is on")
        val frame = sample.evaluation.sketches.getValue(sketch.id).frame
        assertTrue(abs(frame.origin.z - 20.0) < 1e-9, "on the plate's top, 20 mm up")
        assertEquals(Vec3.Z, sample.view.turning, "and the view turns to face it")
    }

    @Test
    fun escapeStepsBackOutOfDrawingThenPickingThenTheToolThenTheSketch() {
        part.newSketch()
        workspace.runKeys("C")
        pointer().click(pixel(10.0, 10.0), adding = false)
        assertEquals(1, part.view.sketch.placed.size)
        workspace.runKeys("Escape")
        assertEquals(emptyList(), part.view.sketch.placed, "the curve half drawn goes")
        assertEquals(SketchTool.CIRCLE, part.view.sketch.tool)
        workspace.runKeys("Escape")
        assertEquals(SketchTool.SELECT, part.view.sketch.tool)
        workspace.runKeys("Escape")
        assertEquals(null, part.view.sketch.feature, "then the sketch closes")
    }
}
