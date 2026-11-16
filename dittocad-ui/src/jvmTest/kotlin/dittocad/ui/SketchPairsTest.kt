package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every pair of sketch items a two-item constraint takes, made from the picks and held by the solver: touching, concentric,
 * coincident and the distance between any two (report: "I can't make 2 circles touching").
 */
class SketchPairsTest {
    private val part = Session(Part(), "bracket")
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    init {
        part.newSketch()
    }

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(at: Vec2): Offset = camera.project(Vec3(at.x, at.y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() =
        part.evaluation.sketches[sketch] ?: error("not solved: ${part.evaluation.outcomes[sketch]} ${definition().constraints}")

    private fun at(point: SketchPointId) = solved().geometry.points.getValue(point)

    private fun line(from: Vec2, to: Vec2): SketchCurve.Line {
        part.editSketch(sketch) { it.withLine(Placed.Free(from), Placed.Free(to)).first }
        return definition().curves.last() as SketchCurve.Line
    }

    private fun circle(centre: Vec2, radius: Double): SketchCurve {
        part.editSketch(sketch) { it.withCircle(Placed.Free(centre), centre + Vec2(radius, 0.0)) }
        return definition().curves.last()
    }

    private fun arc(centre: Vec2, radius: Double): SketchCurve {
        part.editSketch(sketch) {
            it.withArc(Placed.Free(centre), Placed.Free(centre + Vec2(radius, 0.0)), Placed.Free(centre + Vec2(0.0, radius)))
        }
        return definition().curves.last()
    }

    /** [kind] made from [items] picked first, then the button; the constraint it made, or null where it made none. */
    private fun constrain(kind: ConstraintKind, vararg items: SketchItem): SketchConstraint? {
        val before = definition().constraints.size
        part.view.sketch.pick(null, adding = false)
        items.forEach { part.view.sketch.pick(it, adding = true) }
        part.constrainOrArm(kind, sketch)
        part.view.sketch.arm(null)
        return definition().constraints.drop(before).singleOrNull()
    }

    private fun SketchCurve.item() = SketchItem.Curve(id)

    private fun SketchPointId.item() = SketchItem.Point(this)

    private fun centre(round: SketchCurve) = at(checkNotNull(round.centre))

    private fun radius(round: SketchCurve) = solved().geometry.radii.getValue(round.id)

    /** How far [point] is from the whole line of [line]. */
    private fun fromLine(point: Vec2, line: SketchCurve.Line): Double {
        val (a, b) = at(line.start) to at(line.end)
        val way = b - a
        return abs(way cross (point - a)) / way.length
    }

    private fun holds() = assertTrue(solved().conflicting.isEmpty(), "the sketch solves: ${definition().constraints}")

    private fun close(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) < TOLERANCE, "$what: $expected expected, $actual found")

    /** Moves round [round]'s centre [by], as a drag of it does, and solves. */
    private fun shift(round: SketchCurve, by: Vec2) = part.editSketch(sketch) { s ->
        s.copy(points = s.points.map { if (it.id == round.centre) it.copy(x = it.x + by.x, y = it.y + by.y) else it })
    }

    /** What is under [place] still drags: a press on it is taken, and the drag moves the sketch with the constraints holding. */
    private fun drags(place: Vec2) {
        assertTrue(pointer().grab(pixel(place)), "what is constrained can still be dragged")
        pointer().dragTo(pixel(place + Vec2(3.0, 2.0)))
        pointer().drop()
        holds()
    }

    @Test
    fun aLineAndACircleTouchAlongTheLineWhereItReachesThePointOfTouch() {
        val round = circle(Vec2(0.0, 0.0), 20.0)
        val line = line(Vec2(-30.0, 24.0), Vec2(30.0, 26.0))
        val made = constrain(ConstraintKind.TANGENT, line.item(), round.item())
        assertEquals(SketchConstraint.Tangent(line.id, round.id), made)
        holds()
        close(radius(round), fromLine(centre(round), line), "the line touches the circle")
        drags((at(line.start) + at(line.end)) * 0.5)
        close(radius(round), fromLine(centre(round), line), "and still does after a drag")
    }

    @Test
    fun aShortLineBesideACircleTouchesItAtItsNearerEndNotAlongItsExtension() {
        // As in the report's picture: the line's whole line would touch the circle beyond the line's end.
        val round = circle(Vec2(0.0, 0.0), 25.0)
        val line = line(Vec2(18.0, 18.0), Vec2(50.0, 5.0))
        val made = constrain(ConstraintKind.TANGENT, line.item(), round.item()) as SketchConstraint.Tangent
        assertEquals(line.start, made.at, "it touches at the line's nearer end")
        holds()
        close(radius(round), centre(round).distanceTo(at(line.start)), "that end lies on the circle")
        close(radius(round), fromLine(centre(round), line), "and the line touches it there")
        val marks = constraintMarks(definition(), solved()).filter { it.kind == ConstraintKind.TANGENT }
        // Where a line touches a circle is known only to the square root of how closely the solver holds them.
        assertTrue(marks.single().at.distanceTo(at(line.start)) < MARK_NEAR, "its mark stands where they touch")
    }

    @Test
    fun aLinesEndAndACircleMakeTheLineTouchAtThatEnd() {
        val round = circle(Vec2(0.0, 0.0), 10.0)
        val line = line(Vec2(12.0, 3.0), Vec2(40.0, 20.0))
        val made = constrain(ConstraintKind.TANGENT, line.start.item(), round.item())
        assertEquals(SketchConstraint.Tangent(line.id, round.id, at = line.start), made)
        holds()
        close(radius(round), centre(round).distanceTo(at(line.start)), "the end lies on the circle")
        close(radius(round), fromLine(centre(round), line), "the line touches it")
    }

    @Test
    fun twoCirclesTouchOutsideEachOtherOrOneInsideTheOtherAsDrawn() {
        val a = circle(Vec2(0.0, 0.0), 10.0)
        val b = circle(Vec2(30.0, 5.0), 6.0)
        assertEquals(SketchConstraint.RoundsTouching(b.id, a.id), constrain(ConstraintKind.TANGENT, b.item(), a.item()))
        holds()
        close(radius(a) + radius(b), centre(a).distanceTo(centre(b)), "outside each other, centres as far apart as both radii")
        drags(centre(b) + Vec2(radius(b), 0.0))
        close(radius(a) + radius(b), centre(a).distanceTo(centre(b)), "and after a drag")
        val inner = circle(Vec2(2.0, 1.0), 3.0)
        assertTrue(constrain(ConstraintKind.TANGENT, a.item(), inner.item()) is SketchConstraint.RoundsTouching)
        holds()
        close(radius(a) - radius(inner), centre(a).distanceTo(centre(inner)), "inside, centres as far apart as the radii differ")
    }

    @Test
    fun anArcAndACircleTouch() {
        val a = arc(Vec2(0.0, 0.0), 10.0)
        val b = circle(Vec2(25.0, 20.0), 5.0)
        assertTrue(constrain(ConstraintKind.TANGENT, a.item(), b.item()) is SketchConstraint.RoundsTouching)
        holds()
        close(radius(a) + radius(b), centre(a).distanceTo(centre(b)), "the arc's circle touches the circle")
    }

    @Test
    fun twoLinesNeverTouchAndTheToolSaysWhatItTakes() {
        val a = line(Vec2(0.0, 0.0), Vec2(30.0, 0.0))
        val b = line(Vec2(0.0, 10.0), Vec2(30.0, 20.0))
        assertNull(constrain(ConstraintKind.TANGENT, a.item(), b.item()))
        assertTrue("two circles or arcs" in ConstraintKind.TANGENT.wants(), ConstraintKind.TANGENT.wants())
    }

    @Test
    fun anyTwoCirclesOrArcsAreMadeConcentricAndLetGoAgain() {
        val a = circle(Vec2(0.0, 0.0), 10.0)
        val b = arc(Vec2(5.0, 3.0), 4.0)
        val made = constrain(ConstraintKind.CONCENTRIC, a.item(), b.item())
        assertEquals(SketchConstraint.Concentric(a.id, b.id), made)
        holds()
        close(0.0, centre(a).distanceTo(centre(b)), "round one centre")
        val index = definition().constraints.indexOf(made)
        part.editSketch(sketch) { it.without(listOf(SketchItem.Constraint(index))) }
        shift(b, Vec2(3.0, 2.0))
        assertTrue(centre(a).distanceTo(centre(b)) > 1.0, "taken away, they move apart")
    }

    @Test
    fun aCircleDrawnOnAnotherCentreIsConcentricByAConstraintThatCanBeTakenAway() {
        val a = circle(Vec2(0.0, 0.0), 10.0)
        val on = Placed.OnPoint(checkNotNull(a.centre), Vec2(0.0, 0.0))
        part.editSketch(sketch) { it.withCircle(on, Vec2(5.0, 0.0)) }
        val b = definition().curves.last()
        assertTrue(a.centre != b.centre, "each circle has a centre of its own")
        val index = definition().constraints.indexOf(SketchConstraint.Concentric(b.id, a.id))
        assertTrue(index >= 0, "they are held concentric by a constraint shown: ${definition().constraints}")
        assertTrue(constraintMarks(definition(), solved()).any { it.kind == ConstraintKind.CONCENTRIC })
        part.editSketch(sketch) { it.without(listOf(SketchItem.Constraint(index))) }
        shift(b, Vec2(3.0, 2.0))
        assertTrue(centre(a).distanceTo(centre(b)) > 1.0, "taken away, they move apart")
    }

    @Test
    fun aPointAndACurveAreMadeCoincident() {
        val round = circle(Vec2(0.0, 0.0), 10.0)
        val line = line(Vec2(12.0, 3.0), Vec2(40.0, 20.0))
        assertEquals(SketchConstraint.OnCurve(line.start, round.id), constrain(ConstraintKind.COINCIDENT, line.start.item(), round.item()))
        holds()
        close(radius(round), centre(round).distanceTo(at(line.start)), "the point lies on the circle")
    }

    /** A distance made from two picks, set to [value] mm, and what the solved sketch then measures. */
    private fun dimensioned(value: Double, measure: () -> Double, vararg items: SketchItem): SketchConstraint {
        val made = assertNotNull(constrain(ConstraintKind.DIMENSION, *items), "a distance is made")
        val index = definition().constraints.indexOf(made)
        part.editSketch(sketch) { it.resizedAt(index, "$value mm") }
        holds()
        close(value, measure(), "the distance set holds")
        return made
    }

    @Test
    fun aDistanceIsMadeBetweenAnyTwoPicks() {
        val a = circle(Vec2(0.0, 0.0), 10.0)
        val b = circle(Vec2(0.0, 0.0), 6.0).also {
            part.editSketch(sketch) { s -> s.constrained(SketchConstraint.Concentric(a.id, it.id)) }
        }
        assertTrue(
            dimensioned(3.0, { radius(a) - radius(b) }, a.item(), b.item()) is SketchConstraint.CurveGap,
            "round one centre: the gap between them",
        )
        val far = circle(Vec2(40.0, 0.0), 5.0)
        assertTrue(
            dimensioned(45.0, { centre(a).distanceTo(centre(far)) }, a.item(), far.item()) is SketchConstraint.Distance,
            "apart: between their centres",
        )
        val line = line(Vec2(-20.0, 30.0), Vec2(20.0, 30.5))
        assertTrue(dimensioned(15.0, { fromLine(centre(a), line) - radius(a) }, line.item(), a.item()) is SketchConstraint.CurveGap)
        val other = line(Vec2(-20.0, 50.0), Vec2(20.0, 50.5))
        assertTrue(
            dimensioned(8.0, { fromLine(at(other.start), line) }, line.item(), other.item()) is SketchConstraint.CurveGap,
            "two lines: held parallel that far apart",
        )
        close(at(other.start).let { fromLine(it, line) }, fromLine(at(other.end), line), "parallel")
        val lone = line(Vec2(60.0, -10.0), Vec2(70.0, -12.0))
        assertTrue(
            dimensioned(4.0, {
                centre(far).distanceTo(at(lone.end)) - radius(far)
            }, lone.end.item(), far.item()) is SketchConstraint.PointGap,
            "a point and a circle: from its round",
        )
        assertTrue(dimensioned(7.0, { fromLine(at(lone.start), line) }, lone.start.item(), line.item()) is SketchConstraint.PointGap)
        assertTrue(
            dimensioned(40.0, {
                at(lone.start).distanceTo(at(other.end))
            }, lone.start.item(), other.end.item()) is SketchConstraint.Distance,
        )
    }

    @Test
    fun theGapsAreSizesShownOnTheSketchAndNamedByWhatTheyHold() {
        val a = circle(Vec2(0.0, 0.0), 10.0)
        val line = line(Vec2(-20.0, 30.0), Vec2(20.0, 32.0))
        val made = assertNotNull(constrain(ConstraintKind.DIMENSION, line.item(), a.item()))
        val index = definition().constraints.indexOf(made)
        assertTrue(sketchSizes(definition(), solved(), emptyMap()).any { it.first == index }, "it is drawn as a dimension")
        assertNotNull(measuredBetween(made, definition(), solved()), "between the line and the circle")
        assertTrue(" between " in SketchNames(definition(), solved()).constraint(made))
    }

    private companion object {
        const val TOLERANCE = 1e-6
        const val MARK_NEAR = 1e-3
    }
}
