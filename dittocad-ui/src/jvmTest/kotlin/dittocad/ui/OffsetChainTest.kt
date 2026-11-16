package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 352: an offset of a chain or loop has one distance to edit and a side to flip, and is made from what is picked
 * or with the tool, on drawn curves and on a face's outline alike.
 */
class OffsetChainTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun sketch() = checkNotNull(part.view.sketch.feature)

    private fun pointer() = SketchPointer(part, sketch(), camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double, z: Double = 0.0): Offset =
        camera.project(Vec3(x, y, z), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun definition() = (part.part.feature(sketch()).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch())

    private fun offsets() = definition().constraints.withIndex().filter { it.value is SketchConstraint.Offset }

    /** A 30 by 20 rectangle from the origin, drawn with the rectangle tool. */
    private fun rectangle() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        workspace.runKeys("S")
    }

    /** How much wider and taller the copies' span is than the span of the curves they copy, as solved. */
    private fun copiesSpan(): Pair<Double, Double> {
        fun span(curves: List<dittocad.model.document.SketchCurveId>): Pair<Double, Double> {
            val places = curves.flatMap { id ->
                definition().curves.single { it.id == id }.points
            }.map { solved().geometry.points.getValue(it) }
            return (places.maxOf { it.x } - places.minOf { it.x }) to (places.maxOf { it.y } - places.minOf { it.y })
        }
        val held = offsets().map { it.value as SketchConstraint.Offset }
        val (copies, froms) = span(held.map { it.curve }) to span(held.map { it.from })
        return (copies.first - froms.first) to (copies.second - froms.second)
    }

    /** How wide the copies stand, as solved. */
    private fun offsetWidth(): Double {
        val places = offsets().flatMap { (_, c) -> definition().curves.single { it.id == (c as SketchConstraint.Offset).curve }.points }
            .map { solved().geometry.points.getValue(it) }
        return places.maxOf { it.x } - places.minOf { it.x }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) < 1e-6, "$what: expected $expected, got $actual")

    @Test
    fun aLoopsOffsetShowsOneDistanceThatSetsTheWholeLoop() {
        rectangle()
        part.view.sketch.picked = definition().curves.map { SketchItem.Curve(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        assertEquals(4, offsets().size)
        val shown = sketchSizes(definition(), solved(), emptyMap()).filter { (index, _) ->
            definition().constraints[index] is SketchConstraint.Offset
        }
        assertEquals(1, shown.size, "one distance for the whole loop")
        part.editSketch(sketch()) { it.resizedAt(shown.single().first, "3 mm") }
        assertTrue(offsets().all { (_, c) -> (c as SketchConstraint.Offset).value == "3 mm" }, "every side took the distance")
        val (across, up) = copiesSpan()
        assertNear(6.0, across, "3 mm out on both sides")
        assertNear(6.0, up, "3 mm out above and below")
    }

    @Test
    fun aFlippedOffsetStandsAsFarOnTheOtherSideWithTheSameSize() {
        rectangle()
        part.view.sketch.picked = definition().curves.map { SketchItem.Curve(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        part.editSketch(sketch()) { it.resizedAt(offsets().first().index, "3 mm") }
        val copy = (offsets().first().value as SketchConstraint.Offset).curve
        part.view.sketch.picked = listOf(SketchItem.Curve(copy))
        assertTrue(workspace.runCommand(SketchCommands.FLIP_OFFSET))
        assertEquals(4, offsets().size, "the whole loop flipped together")
        assertTrue(offsets().all { (_, c) -> (c as SketchConstraint.Offset).value == "3 mm" }, "with the same size")
        assertEquals(emptySet(), solved().conflicting)
        val (across, up) = copiesSpan()
        assertNear(-6.0, across, "3 mm in on both sides")
        assertNear(-6.0, up, "3 mm in above and below")
        // And back out again.
        part.view.sketch.picked = listOf(SketchItem.Constraint(offsets().first().index))
        assertTrue(workspace.runCommand(SketchCommands.FLIP_OFFSET))
        assertNear(6.0, copiesSpan().first, "flipped back out")
    }

    @Test
    fun withNothingPickedTheToolOffsetsTheLoopClicked() {
        rectangle()
        part.view.sketch.picked = emptyList()
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        assertEquals(SketchTool.OFFSET, part.view.sketch.tool, "the offset tool waits for a curve")
        pointer().click(pixel(15.0, 0.0), adding = false)
        assertEquals(4, offsets().size, "the click took the whole loop the side is part of")
        assertEquals(emptySet(), solved().conflicting)
        // The copy closes a band round the rectangle, whose own inside is a region too.
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
    }

    @Test
    fun anOffsetOfAFacesOutlineFollowsTheFace() {
        val plate = FeatureId("F1")
        part.change(Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first)
        part.newSketch(faceLink = FaceLink(BodyId(plate.value), "${plate.value}.top"))
        assertTrue(workspace.answerQuestion("U"))
        part.view.sketch.picked = definition().curves.map { SketchItem.Curve(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        part.editSketch(sketch()) { it.resizedAt(offsets().first().index, "2 mm") }
        // Flipped inside the face, 2 mm in all round.
        part.view.sketch.picked = listOf(SketchItem.Constraint(offsets().first().index))
        assertTrue(workspace.runCommand(SketchCommands.FLIP_OFFSET))
        assertNear(-4.0, copiesSpan().first, "2 mm in from both sides of the face")
        part.change(
            part.part.updating(plate) { feature: Feature ->
                feature.copy(
                    definition = (feature.definition as ExtrudeFeature).copy(
                        profile = ProfileDefinition.Rectangle("50 mm", "30 mm"),
                    ),
                )
            },
        )
        assertNear(-4.0, copiesSpan().first, "still 2 mm in")
        assertNear(46.0, offsetWidth(), "the offset followed the face, 2 mm in from its 50 mm")
        assertTrue(definition().curves.count { it is SketchCurve.Line } == 8)
        assertEquals(emptyList(), part.evaluation.problems)
    }

    /** The offset tool taken with nothing picked, and the rectangle's bottom side clicked: the copy now follows the pointer. */
    private fun startPlacing() {
        rectangle()
        part.view.sketch.picked = emptyList()
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        pointer().click(pixel(15.0, 0.0), adding = false)
        assertEquals(4, offsets().size)
        assertTrue(part.view.sketch.offsetting != null, "the copy follows the pointer until it is placed")
    }

    @Test
    fun anOffsetBeingPlacedFollowsThePointerAndAClickPlacesItAsOneStep() {
        startPlacing()
        pointer().hover(pixel(15.0, -5.0))
        assertNear(10.0, copiesSpan().first, "5 mm out, as far as the pointer below the side")
        pointer().hover(pixel(15.0, -4.0))
        assertNear(8.0, copiesSpan().first, "4 mm out as the pointer came nearer")
        val corners = definition().curves.filter { c -> offsets().none { (_, o) -> (o as SketchConstraint.Offset).curve == c.id } }
            .flatMap { it.points }.map { solved().geometry.points.getValue(it) }
        // Within the rounding of the distance written for where the pointer is.
        assertTrue(abs(30.0 - (corners.maxOf { it.x } - corners.minOf { it.x })) < 1e-3, "the rectangle it copies stays as it was")
        assertTrue(abs(corners.minOf { it.y }) < 1e-3, "and where it was")
        pointer().click(pixel(15.0, -4.0), adding = false)
        assertEquals(null, part.view.sketch.offsetting, "placed")
        assertEquals(SketchTool.OFFSET, part.view.sketch.tool, "the tool waits for the next")
        assertEquals(emptySet(), solved().conflicting)
        part.undo()
        assertEquals(0, offsets().size, "one undo takes the whole offset back")
    }

    @Test
    fun anOffsetBeingPlacedTurnsToTheSideThePointerIsOn() {
        startPlacing()
        pointer().hover(pixel(15.0, -3.0))
        assertNear(6.0, copiesSpan().first, "3 mm outside")
        pointer().hover(pixel(15.0, 2.0))
        assertNear(-4.0, copiesSpan().first, "2 mm inside, with the pointer inside")
        assertEquals(4, offsets().size, "the whole loop turned")
        pointer().hover(pixel(15.0, -1.5))
        assertNear(3.0, copiesSpan().first, "and back out")
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun aDistanceTypedWhilePlacingPlacesTheOffsetAtIt() {
        startPlacing()
        pointer().hover(pixel(15.0, -5.0))
        "2.5".forEach { assertTrue(part.typeSize(it), "a distance can be typed while the offset follows") }
        assertTrue(part.placeTyped())
        assertEquals(null, part.view.sketch.offsetting)
        assertTrue(offsets().all { (_, c) -> (c as SketchConstraint.Offset).value == "2.5 mm" }, "held at what was typed")
        assertNear(5.0, copiesSpan().first, "2.5 mm out on the side the pointer was")
    }

    @Test
    fun escapeAndARightClickTakeBackAnOffsetBeingPlaced() {
        startPlacing()
        pointer().hover(pixel(15.0, -5.0))
        workspace.runKeys("Escape")
        assertEquals(0, offsets().size, "Escape took the offset back")
        assertEquals(SketchTool.OFFSET, part.view.sketch.tool, "the tool stays for another go")
        pointer().click(pixel(15.0, 0.0), adding = false)
        pointer().hover(pixel(15.0, -5.0))
        assertTrue(part.cancelOffsetAndStop(), "a right click cancels the tool")
        assertEquals(0, offsets().size, "taking the offset back with it")
        assertEquals(SketchTool.SELECT, part.view.sketch.tool)
    }
}
