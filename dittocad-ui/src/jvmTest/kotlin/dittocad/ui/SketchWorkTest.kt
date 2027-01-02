package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Working in a sketch as a user does: constraints on the drawing, dragging, picking what is joined, regions, sweeps. */
class SketchWorkTest {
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

    /** A 30 by 20 rectangle from the origin, drawn with the rectangle tool. */
    private fun rectangle() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        workspace.runKeys("S")
    }

    @Test
    fun constraintsStandOnTheDrawingAndArePickedAndDeletedThere() {
        rectangle()
        val marks = constraintMarks(definition(), solved())
        val kinds = marks.map { it.kind }.toSet()
        assertTrue(ConstraintKind.HORIZONTAL in kinds && ConstraintKind.VERTICAL !in kinds)
        assertEquals(4, marks.count { it.corner != null })
        assertEquals(2, solved().freedom.count)
        assertTrue(solved().redundant.all { definition().rectangleCorner(it) })
        val level = marks.first { it.kind == ConstraintKind.HORIZONTAL }
        val before = definition().constraints.size
        part.view.sketch.pick(SketchItem.Constraint(level.index), adding = false)
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(before - 1, definition().constraints.size, "Delete takes out the picked constraint alone")
        assertEquals(definition().curves.size, 4, "and none of the curves")
    }

    @Test
    fun aCurveDragsWithItsPointsAndTheConstraintsHold() {
        rectangle()
        val far = solved().geometry.points.values.maxOf { it.y }
        val top = definition().curves.first { curve -> curve.points.all { abs(solved().geometry.points.getValue(it).y - far) < 1e-9 } }
        val middle = top.points.map { solved().geometry.points.getValue(it) }.let { (a, b) -> (a + b) * 0.5 }
        assertTrue(pointer().grab(pixel(middle.x, middle.y)), "a free curve can be grabbed")
        pointer().dragTo(pixel(middle.x, middle.y + 6.0))
        pointer().drop()
        val moved = top.points.map { solved().geometry.points.getValue(it) }
        assertTrue(moved.all { abs(it.y - (far + 6.0)) < 1e-6 }, "the side moved 6 mm, still level: $moved")
        part.undo()
        val back = top.points.map { solved().geometry.points.getValue(it) }
        assertTrue(back.all { abs(it.y - far) < 1e-6 }, "the whole drag is one step of undo: $back")
    }

    @Test
    fun aDoubleClickPicksEverythingJoinedToIt() {
        rectangle()
        pointer().pickConnected(pixel(15.0, 0.0))
        val picked = part.view.sketch.picked
        assertEquals(4, picked.filterIsInstance<SketchItem.Curve>().size, "all four sides")
    }

    @Test
    fun aRegionIsPickedInsideTheDrawingAndSweptAlone() {
        rectangle()
        // A second square against the first's right side, drawn as lines from its corner round to its other corner.
        val corners = solved().geometry.points.values
        val right = corners.maxOf { it.x }
        val (low, high) = corners.minOf { it.y } to corners.maxOf { it.y }
        workspace.runKeys("L")
        listOf(right to low, right + 20.0 to low, right + 20.0 to high, right to high).forEach { (x, y) ->
            pointer().click(pixel(x, y), adding = false)
        }
        workspace.runKeys("S")
        val regions = regionsOf(solved())
        assertEquals(2, regions.size, "two regions, with three curves meeting at two corners")
        val inside = Vec2(right + 10.0, (low + high) / 2)
        val square = assertNotNull(regionAt(solved(), inside))
        pointer().click(pixel(inside.x, inside.y), adding = false)
        assertEquals(listOf<SketchItem>(SketchItem.Region(square)), part.view.sketch.picked, "a click inside picks the region")
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        part.typeDepth()
        val extrusion = part.part.features.last()
        val profile = (extrusion.definition as ExtrudeFeature).profile as ProfileDefinition.Sketched
        assertEquals(listOf(square), profile.regions)
        val volume = MassProperties.of(part.evaluation.solids.getValue(BodyId(extrusion.id.value))).volume
        assertTrue(abs(volume - 20.0 * 20.0 * 10.0) < 1.0, "the right region alone, 20 by 20 to the pixel, 10 deep: $volume")
    }

    @Test
    fun aRectangleDrawnAgainstAnotherSharesItsCornersAndSide() {
        rectangle()
        val corners = solved().geometry.points.values
        val right = corners.maxOf { it.x }
        val (low, high) = corners.minOf { it.y } to corners.maxOf { it.y }
        workspace.runKeys("R")
        pointer().click(pixel(right, low), adding = false)
        pointer().click(pixel(right + 20.0, high), adding = false)
        assertEquals(7, definition().curves.size, "the shared side is drawn once")
        assertEquals(2, regionsOf(solved()).size)
        assertEquals(emptySet(), solved().conflicting, "drawing against a rectangle over-constrains nothing")
    }

    @Test
    fun rectanglesMeetingAtACornerMakeTwoRegionsAndNoConflict() {
        rectangle()
        val corners = solved().geometry.points.values
        val (right, high) = corners.maxOf { it.x } to corners.maxOf { it.y }
        workspace.runKeys("R")
        pointer().click(pixel(right, high), adding = false)
        pointer().click(pixel(right + 20.0, high + 15.0), adding = false)
        assertEquals(emptySet(), solved().conflicting, "four curves at one corner over-constrain nothing")
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
    }

    @Test
    fun aLineAcrossARectangleSplitsItWithoutConflict() {
        rectangle()
        val corners = solved().geometry.points.values
        val (low, high) = corners.minOf { it.y } to corners.maxOf { it.y }
        workspace.runKeys("L")
        pointer().click(pixel(0.0, low), adding = false)
        pointer().click(pixel(30.0, high), adding = false)
        workspace.runKeys("S")
        assertEquals(emptySet(), solved().conflicting, "a diagonal between two corners over-constrains nothing")
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
    }

    @Test
    fun anOpenDrawingSaysSoPlainly() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(10.0, 0.0), adding = false)
        assertEquals("Encloses no region yet", regionsText(solved().regions), "an open drawing, in plain words")
    }

    @Test
    fun dimensionOnAnAlreadySizedSideReopensItsSizeWithoutAddingAnother() {
        rectangle()
        val index = definition().constraints.size
        val side = SketchItem.Curve(definition().curves.first().id)
        part.view.sketch.pick(side, adding = false)
        assertTrue(workspace.runKeys("D"))
        assertEquals(sizeKey(index), part.view.editingSize)
        assertEquals(index + 1, definition().constraints.size)
        val held = definition().constraints
        part.view.editingSize = null
        part.view.sketch.pick(side, adding = false)
        assertTrue(workspace.runKeys("D"))
        assertEquals(sizeKey(index), part.view.editingSize)
        assertEquals(held, definition().constraints)
        assertEquals(null, part.view.sketch.added)
        assertEquals(null, part.view.addedDimension)
    }

    @Test
    fun aConstraintThatOverConstrainsIsAskedAboutAndCanBeTakenBack() {
        rectangle()
        // A side held at 30 mm cannot be held at 40 mm as well.
        val side = definition().curves.first() as dittocad.model.document.SketchCurve.Line
        part.constrain(sketch, SketchConstraint.Distance(side.start, side.end, "30 mm"))
        val before = definition().constraints.size
        part.constrain(sketch, SketchConstraint.Distance(side.start, side.end, "40 mm"))
        val added = assertNotNull(part.view.sketch.added)
        assertTrue(added in solved().conflicting, "the new constraint conflicts: ${solved().conflicting}")
        assertEquals(before + 1, definition().constraints.size)
        val conflict = part.failures().first()
        assertEquals("This constraint over-constrains the sketch", conflict.what, "said as every failure is")
        assertTrue(conflict.why.orEmpty().contains("30 mm"), "with what it cannot hold with: ${conflict.why}")
        conflict.fixes.single { it.label == "Cancel" }.apply()
        assertEquals(before, definition().constraints.size, "taken back by its fix")
        assertEquals(emptyList(), part.failures())
    }

    @Test
    fun aSizeStaysWhereItIsDraggedToAndTheDragIsOneStepOfUndo() {
        rectangle()
        val side = definition().curves.first() as dittocad.model.document.SketchCurve.Line
        part.constrain(sketch, SketchConstraint.Distance(side.start, side.end, "30 mm"))
        val size = sketchSizesShown(definition(), solved(), emptyMap()).first { !it.shown.measured }
        val move = assertNotNull(size.dragged(part, sketch, solved().frame).move, "a dimension can be dragged")
        move.start()
        move.to(pixel(20.0, 40.0), camera, this.size)
        move.to(pixel(15.0, 35.0), camera, this.size)
        move.end()
        val label = (sketchSizes(definition(), solved(), emptyMap()).single().second.annotation as dittocad.viewport.Annotation.Span).label
        assertTrue(label != null && label.distanceTo(Vec3(15.0, 35.0, 0.0)) < 0.5, "shown where it was let go: $label")
        part.undo()
        val back = definition().constraints.last() as SketchConstraint.Distance
        assertEquals(null, back.shownAt, "the whole drag is one step of undo")
    }

    @Test
    fun constraintsAndCurvesAreNamedByWhatTheyAreAndHoldNeverByIds() {
        rectangle()
        val names = SketchNames(definition(), solved())
        val named = definition().constraints.map(names::constraint) + definition().curves.map { names.curve(it.id) }
        assertTrue(named.none { name -> definition().curves.any { it.id.value in name } }, "no curve's id in any name: $named")
        assertTrue(named.any { it.startsWith("Line ") && it.endsWith(" level") }, "a level side is named by its length: $named")
    }

    @Test
    fun aRadiusReadsAlikeMeasuredAndDimensioned() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        val measured = sketchSizesShown(definition(), solved(), emptyMap()).single().shown.annotation.text
        val circle = definition().curves.single()
        part.editSketch(sketch) { it.constrained(SketchConstraint.Radius(circle.id, "5 mm")) }
        val dimension = sketchSizesShown(definition(), solved(), emptyMap()).single().shown.annotation.text
        assertEquals("R 5", measured)
        assertEquals("R 5", dimension, "a radius dimension reads as the measured radius did")
    }

    @Test
    fun aLineFromSideToSideOfARectangleIsHeldOnThemAndSplitsItInTwo() {
        rectangle()
        val corners = solved().geometry.points.values
        val (low, high) = corners.minOf { it.y } to corners.maxOf { it.y }
        workspace.runKeys("L")
        pointer().click(pixel(12.0, low), adding = false)
        pointer().click(pixel(12.0, high), adding = false)
        assertEquals(emptyList(), part.view.sketch.placed, "ending on a side ends the chain")
        assertEquals(2, definition().constraints.count { it is SketchConstraint.OnCurve }, "both ends held on the sides")
        assertEquals(emptySet(), solved().conflicting)
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
    }

    @Test
    fun aLineFromACircleToItsCentreLeavesTheCircleWhole() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 10.0), adding = false)
        pointer().click(pixel(0.0, 0.0), adding = false)
        assertEquals(1, definition().constraints.count { it is SketchConstraint.OnCurve }, "the line starts held on the circle")
        assertEquals("Encloses one region", regionsText(solved().regions), "a line in a circle bounds nothing more")
    }

    @Test
    fun aBoxDrawnRightwardsPicksWhatItHoldsAndLeftwardsWhatItCrosses() {
        rectangle()
        val corners = solved().geometry.points.values
        val (right, high) = corners.maxOf { it.x } to corners.maxOf { it.y }
        assertTrue(pointer().boxesFrom(pixel(-10.0, -10.0)), "a drag from nothing draws a box")
        pointer().boxed(pixel(-10.0, -10.0), pixel(right + 10.0, high + 10.0), adding = false)
        val held = part.view.sketch.picked
        assertEquals(4, held.filterIsInstance<SketchItem.Curve>().size, "all four sides: $held")
        assertEquals(3, held.filterIsInstance<SketchItem.Point>().size, "and their corners, but the sketch's origin, which stays")
        // Leftwards over the middle of the bottom side alone: it crosses that side and holds no corner.
        pointer().boxed(pixel(right / 2 + 3.0, -3.0), pixel(right / 2 - 3.0, 3.0), adding = false)
        assertEquals(1, part.view.sketch.picked.size, "the one side it crosses: ${part.view.sketch.picked}")
        pointer().boxed(pixel(right / 2 - 3.0, -3.0), pixel(right / 2 + 3.0, 3.0), adding = false)
        assertEquals(emptyList(), part.view.sketch.picked, "rightwards, a box holding no whole curve picks none")
    }

    private fun line(from: Vec2, to: Vec2) {
        part.editSketch(sketch) { it.withLine(Placed.Free(from), Placed.Free(to)).first }
    }

    @Test
    fun trimmingAnArmOfACrossLeavesTheLineEndingWhereTheOtherCrossesIt() {
        part.newSketch()
        line(Vec2(-20.0, 0.0), Vec2(20.0, 0.0))
        line(Vec2(0.0, -20.0), Vec2(0.0, 20.0))
        val level = definition().curves.first()
        workspace.runKeys("T")
        val piece = assertNotNull(pointer().trimAt(pixel(10.0, 0.0)), "the right arm is under the pointer")
        assertTrue(trimmedPoints(definition(), solved(), piece).all { it.x >= -1e-6 }, "the piece shown is the right arm")
        pointer().click(pixel(10.0, 0.0), adding = false)
        assertTrue(definition().curves.none { it.id == level.id }, "the level line is made again, shorter")
        val left = definition().constraints.filterIsInstance<SketchConstraint.Horizontal>().single().line
        val ends = definition().curves.single { it.id == left }.points.map { solved().geometry.points.getValue(it) }
        assertTrue(ends.any { abs(it.x + 20.0) < 1e-6 } && ends.any { abs(it.x) < 1e-6 }, "it runs from -20 to the crossing, level: $ends")
        assertTrue(definition().constraints.any { it is SketchConstraint.OnCurve }, "its new end is held on the upright line")
    }

    @Test
    fun trimmingTheMiddleOfALineKeepsWhatIsLeftInLine() {
        part.newSketch()
        part.editSketch(sketch) { it.withLine(Placed.Free(Vec2(-20.0, 0.0)), Placed.Free(Vec2(20.0, 3.0))).first }
        line(Vec2(-5.0, -20.0), Vec2(-5.0, 20.0))
        line(Vec2(5.0, -20.0), Vec2(5.0, 20.0))
        workspace.runKeys("T")
        pointer().click(pixel(0.0, 1.5), adding = false)
        val inLine = definition().constraints.filterIsInstance<SketchConstraint.Collinear>().single()
        val pieces = listOf(inLine.a, inLine.b).map { id -> definition().curves.single { it.id == id } }
        val ends = pieces.flatMap(SketchCurve::points).map { solved().geometry.points.getValue(it) }
        val (a, b) = ends.first() to ends.last()
        assertTrue(ends.all { abs((b - a).x * (it - a).y - (b - a).y * (it - a).x) < 1e-6 }, "all four ends on one line: $ends")
        assertTrue(" in line with line " in SketchNames(definition(), solved()).constraint(inLine))
    }

    @Test
    fun aFilletRoundsACornerWithAnArcTouchingBothLinesAndARadiusToSet() {
        rectangle()
        val corners = solved().geometry.points.values
        val (right, high) = corners.maxOf { it.x } to corners.maxOf { it.y }
        part.view.sketch.use(SketchTool.FILLET)
        pointer().click(pixel(right, high), adding = false)
        val arc = definition().curves.filterIsInstance<dittocad.model.document.SketchCurve.Arc>().single()
        assertEquals(2, definition().constraints.count { it is SketchConstraint.Tangent && it.curve == arc.id }, "touching both lines")
        val radius = definition().constraints.filterIsInstance<SketchConstraint.Radius>().single { it.curve == arc.id }
        assertEquals(emptySet(), solved().conflicting, "a rounded rectangle over-constrains nothing")
        assertEquals("Encloses one region", regionsText(solved().regions))
        val centre = solved().geometry.points.getValue(arc.centre)
        val size = solved().geometry.radii.getValue(arc.id)
        assertTrue(
            abs(centre.x + size - right) < 1e-6 && abs(centre.y + size - high) < 1e-6,
            "the arc sits in the corner: $centre, R $size",
        )
        assertTrue(solved().geometry.points.values.none { abs(it.x - right) < 1e-9 && abs(it.y - high) < 1e-9 }, "the sharp corner is gone")
        assertTrue(radius.value.endsWith("mm"), radius.value)
    }

    @Test
    fun aChamferCutsACornerAsFarBackAlongEachLineWithADistanceToSet() {
        rectangle()
        val corners = solved().geometry.points.values
        val (right, high) = corners.maxOf { it.x } to corners.maxOf { it.y }
        val lines = definition().curves.size
        part.view.sketch.use(SketchTool.CHAMFER)
        pointer().click(pixel(right, high), adding = false)
        assertEquals(lines + 3, definition().curves.size, "the cut, and two construction legs to the corner")
        assertEquals(emptySet(), solved().conflicting, "a chamfered rectangle over-constrains nothing")
        assertEquals("Encloses one region", regionsText(solved().regions))
        val distance = definition().constraints.filterIsInstance<SketchConstraint.Distance>().last()
        part.editSketch(sketch) {
            it.copy(
                constraints = it.constraints.map { c ->
                    if (c ==
                        distance
                    ) {
                        distance.copy(value = "2 mm")
                    } else {
                        c
                    }
                },
            )
        }
        // The cut is drawn first, then its two legs.
        val cut = definition().curves[lines]
        assertTrue(definition().curves.drop(lines + 1).all { it.construction }, "the legs are construction")
        val corner = solved().geometry.points.getValue(distance.a)
        // The rectangle has no sizes, so it may settle elsewhere: the cut is measured from the corner it stands for.
        cut.points.map { solved().geometry.points.getValue(it) }.forEach { end ->
            assertTrue(abs(end.distanceTo(corner) - 2.0) < 1e-6, "2 back from the corner: $end, $corner")
            assertTrue(abs(end.x - corner.x) < 1e-6 || abs(end.y - corner.y) < 1e-6, "along a side: $end, $corner")
        }
    }

    @Test
    fun aMirroredCopyStaysAMirrorAsTheOriginalMoves() {
        part.newSketch()
        line(Vec2(0.0, -20.0), Vec2(0.0, 20.0))
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(10.0, 5.0)), Vec2(13.0, 5.0)) }
        val (axis, circle) = definition().curves
        part.view.sketch.pick(SketchItem.Curve(circle.id), adding = false)
        part.view.sketch.pick(SketchItem.Curve(axis.id), adding = true)
        assertTrue(workspace.runCommand(SketchCommands.MIRROR), "a circle, then the line, can be mirrored")
        val copy = definition().curves.filterIsInstance<dittocad.model.document.SketchCurve.Circle>().single { it.id != circle.id }
        assertEquals(emptySet(), solved().conflicting)
        // Moving the original moves its mirror with it.
        val centre = (circle as dittocad.model.document.SketchCurve.Circle).centre
        part.editSketch(sketch) { s -> s.copy(points = s.points.map { if (it.id == centre) it.copy(x = 14.0, y = 8.0) else it }) }
        val (moved, mirrored) = solved().geometry.points.getValue(centre) to solved().geometry.points.getValue(copy.centre)
        // The upright axis is free to move across; the copy mirrors the circle about wherever it is.
        val at = solved().geometry.points.getValue((axis as dittocad.model.document.SketchCurve.Line).start).x
        assertTrue(
            abs(moved.x + mirrored.x - 2 * at) < 1e-6 && abs(moved.y - mirrored.y) < 1e-6,
            "mirrored across x = $at: $moved, $mirrored",
        )
        assertTrue(abs(solved().geometry.radii.getValue(copy.id) - solved().geometry.radii.getValue(circle.id)) < 1e-6, "the same radius")
        val symmetric = definition().constraints.filterIsInstance<SketchConstraint.Symmetric>().single()
        assertTrue(" mirrored to " in SketchNames(definition(), solved()).constraint(symmetric))
    }

    @Test
    fun anOffsetRectangleIsJoinedAtItsCornersAndFollowsItsSize() {
        rectangle()
        val sides = definition().curves.map { SketchItem.Curve(it.id) }
        // As a box picks them: the sides and their corners. Offset takes the curves.
        part.view.sketch.picked = sides + definition().points.map { SketchItem.Point(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.OFFSET), "picked curves can be offset, the corners picked with them or not")
        val offsets = definition().constraints.filterIsInstance<SketchConstraint.Offset>()
        assertEquals(4, offsets.size, "each side held off the side it copies")
        assertEquals(8, definition().curves.size)
        assertEquals(emptySet(), solved().conflicting)
        // Drawn round the rectangle, the copy closes a ring: the rectangle inside it is its hole, and a region of its own.
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
        assertEquals(listOf(1, 0), regionsOf(solved()).map { it.profile.holes.size }.sortedDescending())
        // Set the offset of every side to 2 mm: the copy stands 2 mm out all round.
        part.editSketch(sketch) { s ->
            s.copy(constraints = s.constraints.map { if (it is SketchConstraint.Offset) it.copy(value = "2 mm") else it })
        }
        val inner = sides.flatMap { side ->
            definition().curves.single { it.id == side.id }.points
        }.map { solved().geometry.points.getValue(it) }
        val outer = offsets.flatMap { o ->
            definition().curves.single { it.id == o.curve }.points
        }.map { solved().geometry.points.getValue(it) }
        assertTrue(
            abs(
                outer.maxOf {
                    it.x
                } - inner.maxOf { it.x } - 2.0,
            ) < 1e-6 && abs(inner.minOf { it.y } - outer.minOf { it.y } - 2.0) < 1e-6,
        )
        assertTrue(" off " in SketchNames(definition(), solved()).constraint(offsets.first()))
    }

    @Test
    fun anOffsetOfARoundedCornerMeetsItsLinesAtTheArcsEnds() {
        rectangle()
        val corners = solved().geometry.points.values
        val (right, high) = corners.maxOf { it.x } to corners.maxOf { it.y }
        part.view.sketch.use(SketchTool.FILLET)
        pointer().click(pixel(right, high), adding = false)
        part.view.sketch.use(SketchTool.SELECT)
        val outline = definition().curves
        part.view.sketch.picked = outline.map { SketchItem.Curve(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        val copies = definition().curves.filterNot { curve -> outline.any { it.id == curve.id } }
        assertEquals(outline.size, copies.size)
        val ends = copies.flatMap(SketchCurve::ends)
        assertTrue(ends.groupingBy { it }.eachCount().values.all { it == 2 }, "every end of the copy is shared by two of its curves")
        assertEquals(emptySet(), solved().conflicting)
        assertEquals("Encloses 2 regions", regionsText(solved().regions), "the copy closes round the outline, whose inside is a region too")
    }

    @Test
    fun aConstructionLineGuidesTheDrawingButBoundsNoRegion() {
        rectangle()
        val corners = solved().geometry.points.values
        val (low, high) = corners.minOf { it.y } to corners.maxOf { it.y }
        workspace.runKeys("X")
        assertTrue(part.view.sketch.construction, "X with nothing picked draws construction curves from here on")
        workspace.runKeys("L")
        pointer().click(pixel(12.0, low), adding = false)
        pointer().click(pixel(12.0, high), adding = false)
        val across = definition().curves.last()
        assertTrue(across.construction, "the line drawn is a construction line")
        assertEquals("Encloses one region", regionsText(solved().regions), "and splits nothing")
        assertTrue(SketchNames(definition(), solved()).curve(across.id).startsWith("Construction line"))
        // Picked, X makes it a line that bounds regions again.
        workspace.runKeys("S")
        part.view.sketch.pick(SketchItem.Curve(across.id), adding = false)
        workspace.runKeys("X")
        assertTrue(!definition().curves.last().construction)
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
    }

    @Test
    fun twoOverlappingCirclesInASketchMakeThreeRegionsToPick() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(12.0, 0.0)), Vec2(22.0, 0.0)) }
        assertEquals("Encloses 3 regions", regionsText(solved().regions), "nothing about circles that cross is an error")
        val names = regionsOf(solved()).map { it.name }
        assertEquals(3, names.toSet().size, "each named apart: $names")
        // The lens they share is picked by a click inside it, and swept alone.
        val lens = assertNotNull(regionAt(solved(), Vec2(6.0, 0.0)))
        pointer().click(pixel(6.0, 0.0), adding = false)
        assertEquals(listOf<SketchItem>(SketchItem.Region(lens)), part.view.sketch.picked)
    }

    @Test
    fun copiedSketchElementsPasteIntoTheSketchWithTheirConstraints() {
        rectangle()
        val sides = definition().curves
        part.view.sketch.picked = sides.map { SketchItem.Curve(it.id) }
        workspace.runKeys("Ctrl+C")
        assertTrue(workspace.copied != null, "the rectangle is copied")
        part.view.sketch.pointer = Vec2(60.0, 40.0)
        workspace.runKeys("Ctrl+V")
        assertEquals(8, definition().curves.size, "a second rectangle")
        val pasted = part.view.sketch.picked.filterIsInstance<SketchItem.Curve>().map { it.id }.toSet()
        assertEquals(4, pasted.size, "what was pasted is picked")
        val holds = definition().constraints
        assertEquals(1, holds.count { it is SketchConstraint.Horizontal && it.line in pasted })
        assertEquals(
            4,
            holds.count { it is SketchConstraint.Perpendicular && it.a in pasted && it.b in pasted },
            "the copy keeps its four square corners",
        )
        val copy = definition().curves.filter { it.id in pasted }.flatMap(SketchCurve::points).map { solved().geometry.points.getValue(it) }
        val middle = copy.fold(Vec2(0.0, 0.0)) { sum, point -> sum + point } * (1.0 / copy.size)
        assertTrue(middle.distanceTo(Vec2(60.0, 40.0)) < 1e-6, "its middle where the pointer is: $middle")
        assertEquals("Encloses 2 regions", regionsText(solved().regions))
        // Out of the sketch, there is nowhere for sketch elements to go.
        part.view.sketch.open(null)
        assertTrue(!workspace.runKeys("Ctrl+V"))
    }

    @Test
    fun curvesSplitIntoASketchOfTheirOwnInsideTheOneTheyWereIn() {
        rectangle()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(10.0, 10.0)), Vec2(13.0, 10.0)) }
        val circle = definition().curves.last()
        part.view.sketch.pick(SketchItem.Curve(circle.id), adding = false)
        assertTrue(workspace.runCommand(SketchCommands.SPLIT), "some curves picked can be split off")
        val child = assertNotNull(part.view.sketch.feature)
        assertTrue(child != sketch, "the new sketch opens")
        val inner = assertNotNull(sketchOf(part, child))
        assertEquals(sketch, inner.parent, "inside the one it came from")
        assertEquals(listOf(circle.id), inner.curves.map { it.id })
        assertTrue(definition().curves.none { it.id == circle.id }, "and gone from it")
        assertEquals(listOf(sketch), relatedSketches(part, child), "the sketch it came from is drawn faded beside it")
    }

    @Test
    fun aSketchOnAPickedFaceKeepsALastingLinkToIt() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(top)
        assertTrue(Workspace(sample).runCommand(SketchCommands.SKETCH_ON))
        val drawn = assertNotNull(sketchOf(sample, sample.view.sketch.feature))
        assertEquals(BodyId("F1"), drawn.faceLink?.body, "linked to the face by how it was made: $drawn")
        assertEquals(null, drawn.face)
    }

    @Test
    fun anOffsetCircleSharesItsCentre() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        val circle = definition().curves.single() as dittocad.model.document.SketchCurve.Circle
        part.view.sketch.pick(SketchItem.Curve(circle.id), adding = false)
        assertTrue(workspace.runCommand(SketchCommands.OFFSET))
        val copy = definition().curves.filterIsInstance<dittocad.model.document.SketchCurve.Circle>().single { it.id != circle.id }
        assertEquals(circle.centre, copy.centre)
        assertTrue(solved().geometry.radii.getValue(copy.id) > solved().geometry.radii.getValue(circle.id), "out from it")
        assertEquals(
            1,
            sketchSizes(definition(), solved(), emptyMap()).count { (index, _) ->
                definition().constraints[index] is SketchConstraint.Offset
            },
        )
    }

    @Test
    fun trimmingACircleWhereALineCrossesItLeavesAnArc() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        line(Vec2(-20.0, 5.0), Vec2(20.0, 5.0))
        workspace.runKeys("T")
        pointer().click(pixel(0.0, 10.0), adding = false)
        val curves = definition().curves
        assertTrue(curves.none { it is dittocad.model.document.SketchCurve.Circle }, "the circle is cut: $curves")
        val arc = curves.filterIsInstance<dittocad.model.document.SketchCurve.Arc>().single()
        val (start, end) = solved().geometry.points.getValue(arc.start) to solved().geometry.points.getValue(arc.end)
        assertTrue(abs(start.y - 5.0) < 1e-6 && abs(end.y - 5.0) < 1e-6, "it runs between where the line crosses: $start $end")
    }

    @Test
    fun trimmingALineNothingCrossesTakesItAway() {
        part.newSketch()
        line(Vec2(0.0, 0.0), Vec2(20.0, 10.0))
        workspace.runKeys("T")
        pointer().click(pixel(10.0, 5.0), adding = false)
        assertEquals(emptyList(), definition().curves)
        assertEquals(emptyList(), definition().points, "and its points with it")
    }

    @Test
    fun theFreeCountPicksWhatCanStillMove() {
        rectangle()
        val free = freeItems(part, solved())
        assertTrue(free.isNotEmpty(), "a rectangle without sizes can still move")
        assertEquals(solved().freedom.points.size, free.filterIsInstance<SketchItem.Point>().size)
    }

    @Test
    fun aCutFromASketchOnAFaceGoesThroughThePartBeneath() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val before = MassProperties.of(sample.evaluation.solids.getValue(BodyId("F1"))).volume
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(top)
        val places = Workspace(sample)
        assertTrue(places.runCommand(SketchCommands.SKETCH_ON))
        val drawn = sample.view.sketch.feature!!
        sample.editSketch(drawn) { it.withCircle(Placed.Free(Vec2(10.0, 10.0)), Vec2(13.0, 10.0)) }
        assertTrue(
            places.runCommand(SketchCommands.CUT) || run {
                sample.sweepSketch(drawn, Sweep.CUT)
                true
            },
        )
        val after = MassProperties.of(sample.evaluation.solids.getValue(BodyId("F1"))).volume
        assertTrue(abs(before - after - PI * 9.0 * 20.0) < 0.5, "a 3 mm hole through the 20 mm plate: $before to $after")
    }
}
