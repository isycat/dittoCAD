package dittocad.ui

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.splineOf
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An offset stays on one side of the outline it copies all the way round, also past corners that turn in, and typing its
 * distance moves only the copy, never the curves it copies, a spline's copy drawn again through its own shape.
 */
class OffsetSidesTest {
    /** An L of six lines: 40 along the bottom, 30 up the left, 10 thick, its inside corner at (10, 10). */
    private val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 10.0), Vec2(10.0, 10.0), Vec2(10.0, 30.0), Vec2(0.0, 30.0))

    private fun opened(corners: List<Vec2>): Pair<Session, FeatureId> {
        val (withPoints, ids) = corners.fold(SketchDefinition() to emptyList<dittocad.model.document.SketchPointId>()) {
                (sketch, ids),
                at,
            ->
            sketch.addingPoint(at.x, at.y).let { (next, id) -> next to ids + id }
        }
        val sketch = ids.indices.fold(withPoints) { next, i ->
            next.addingCurve { SketchCurve.Line(it, ids[i], ids[(i + 1) % ids.size]) }.first
        }
        val (part, id) = Part().adding("sketch", SketchFeature(sketch))
        return Session(part, "sketch").also { it.view.sketch.open(id) } to id
    }

    private fun Session.definition(id: FeatureId) = (part.feature(id).definition as SketchFeature).sketch

    /** Whether [at] lies inside the outline through [corners]. */
    private fun inside(at: Vec2, corners: List<Vec2>): Boolean = corners.indices.count { i ->
        val (a, b) = corners[i] to corners[(i + 1) % corners.size]
        (a.y > at.y) != (b.y > at.y) && at.x < a.x + (at.y - a.y) / (b.y - a.y) * (b.x - a.x)
    } % 2 == 1

    /** Each copy's middle, with how far it is from the line it copies, in [sketch] as drawn. */
    private fun copies(sketch: SketchDefinition): List<Pair<Vec2, Double>> =
        sketch.constraints.filterIsInstance<SketchConstraint.Offset>().map { held ->
            val line = { id: dittocad.model.document.SketchCurveId ->
                (sketch.curves.single { it.id == id } as SketchCurve.Line).let {
                    sketch.pointsById.getValue(it.start) to
                        sketch.pointsById.getValue(it.end)
                }
            }
            val (c, d) = line(held.curve).let { (a, b) -> Vec2(a.x, a.y) to Vec2(b.x, b.y) }
            val (a, b) = line(held.from).let { (a, b) -> Vec2(a.x, a.y) to Vec2(b.x, b.y) }
            val middle = (c + d) * 0.5
            val across = abs((b.x - a.x) * (middle.y - a.y) - (b.y - a.y) * (middle.x - a.x)) / sqrt((b - a) dot (b - a))
            middle to across
        }

    @Test
    fun anOffsetOfAnOutlineThatTurnsInStaysOutsideAllRound() {
        val (session, id) = opened(outline)
        val sketch = session.definition(id)
        val made = checkNotNull(sketch.offset(session.evaluation.sketches.getValue(id), sketch.curves, at = OffsetDistance(2.0, "2 mm")))
        val copies = copies(made)
        assertEquals(6, copies.size)
        copies.forEach { (middle, across) ->
            assertEquals(2.0, across, NEAR, "each copy 2 mm off its line")
            assertTrue(!inside(middle, outline), "each copy outside the outline, not $middle")
        }
    }

    @Test
    fun anInwardOffsetOfAnOutlineThatTurnsInStaysInsideAllRound() {
        val (session, id) = opened(outline)
        val sketch = session.definition(id)
        val made = checkNotNull(
            sketch.offset(session.evaluation.sketches.getValue(id), sketch.curves, inward = true, at = OffsetDistance(2.0, "2 mm")),
        )
        copies(made).forEach { (middle, across) ->
            assertEquals(2.0, across, NEAR, "each copy 2 mm off its line")
            assertTrue(inside(middle, outline), "each copy inside the outline, not $middle")
        }
    }

    @Test
    fun anOutlineDrawnTheOtherWayRoundGoesOutTheSame() {
        val (session, id) = opened(outline.reversed())
        val sketch = session.definition(id)
        val made = checkNotNull(sketch.offset(session.evaluation.sketches.getValue(id), sketch.curves, at = OffsetDistance(2.0, "2 mm")))
        copies(made).forEach { (middle, _) -> assertTrue(!inside(middle, outline), "each copy outside the outline, not $middle") }
    }

    @Test
    fun typingTheDistanceMovesOnlyTheCopy() {
        val rectangle = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0))
        val (session, id) = opened(rectangle)
        val sketch = session.definition(id)
        val made = checkNotNull(sketch.offset(session.evaluation.sketches.getValue(id), sketch.curves))
        session.editSketch(id) { made }
        val index = session.definition(id).constraints.indexOfFirst { it is SketchConstraint.Offset }
        // As the size field types it: from the sketch as solved now.
        session.editSketch(id) { it.resizedAt(index, "3 mm", session.evaluation.sketches[id], session.evaluation.parameters.inScope) }
        val solved = session.evaluation.sketches.getValue(id)
        assertEquals(emptySet(), solved.conflicting)
        val originals = sketch.curves.flatMap { it.points }.distinct().map { solved.geometry.points.getValue(it) }
        assertEquals(40.0, originals.maxOf { it.x } - originals.minOf { it.x }, NEAR, "the rectangle stays 40 wide")
        assertEquals(30.0, originals.maxOf { it.y } - originals.minOf { it.y }, NEAR, "and 30 tall")
        assertEquals(0.0, originals.minOf { it.x }, NEAR, "where it was")
        val copies = session.definition(id).constraints.filterIsInstance<SketchConstraint.Offset>()
            .flatMap { held ->
                session.definition(id).curves.single { it.id == held.curve }.points
            }.map { solved.geometry.points.getValue(it) }
        assertEquals(46.0, copies.maxOf { it.x } - copies.minOf { it.x }, NEAR, "the copy 3 mm out all round")
    }

    @Test
    fun typingTheDistanceRedrawsASplinesCopyAndLeavesItsOriginal() {
        val bulge = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
        )
        // A box whose top is the bulge, from (40, 30) over to (0, 30), and three lines back round to it.
        val corners = listOf(Vec2(40.0, 30.0), Vec2(0.0, 30.0), Vec2(0.0, 0.0), Vec2(40.0, 0.0))
        val (withPoints, ids) = corners.fold(SketchDefinition() to emptyList<dittocad.model.document.SketchPointId>()) {
                (sketch, ids),
                at,
            ->
            sketch.addingPoint(at.x, at.y).let { (next, id) -> next to ids + id }
        }
        val drawn = (1 until ids.size).fold(withPoints.addingCurve { splineOf(it, ids[0], ids[1], bulge) }.first) { next, i ->
            next.addingCurve { SketchCurve.Line(it, ids[i], ids[(i + 1) % ids.size]) }.first
        }
        val (part, id) = Part().adding("sketch", SketchFeature(drawn))
        val session = Session(part, "sketch").also { it.view.sketch.open(id) }
        val sketch = session.definition(id)
        val made = checkNotNull(sketch.offset(session.evaluation.sketches.getValue(id), sketch.curves, at = OffsetDistance(2.0, "2 mm")))
        session.editSketch(id) { made }
        val original = sketch.curves.single { it is SketchCurve.Spline }.id
        val held = session.definition(id).constraints.filterIsInstance<SketchConstraint.Offset>().single { it.from == original }
        val index = session.definition(id).constraints.indexOfFirst { it is SketchConstraint.Offset }
        session.editSketch(id) { it.resizedAt(index, "3 mm", session.evaluation.sketches[id], session.evaluation.parameters.inScope) }
        val solved = session.evaluation.sketches.getValue(id)
        assertEquals(emptySet(), solved.conflicting)
        val offsets = session.definition(id).constraints.filterIsInstance<SketchConstraint.Offset>()
        assertTrue(offsets.any { it.curve == held.curve && it.from == original }, "the copy keeps its id and its offset")
        val shape = solved.geometry.splines.getValue(original)
        val copy = solved.geometry.splines.getValue(held.curve)
        listOf(0.2, 0.35, 0.5, 0.65, 0.8).forEach { t ->
            val on = bulge.point(t)
            assertEquals(0.0, shape.point(shape.parameter(on)).distanceTo(on), NEAR, "the bulge stays where it was")
            assertEquals(3.0, copy.point(copy.parameter(on)).distanceTo(on), SPLINE_NEAR, "the spline's copy is 3 mm off it at $t")
        }
        val box = sketch.curves.flatMap { it.points }.distinct().map { solved.geometry.points.getValue(it) }
        assertEquals(40.0, box.maxOf { it.x } - box.minOf { it.x }, NEAR, "the box stays 40 wide")
        assertEquals(0.0, box.minOf { it.y }, NEAR, "where it was")
    }

    private companion object {
        const val NEAR = 1e-6
        const val SPLINE_NEAR = 1e-2
    }
}
