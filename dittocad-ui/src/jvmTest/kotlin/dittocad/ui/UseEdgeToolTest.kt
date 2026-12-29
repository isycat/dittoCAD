package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Use edge tool, U in a sketch: a click on an edge of the model draws it into the sketch as the curve it is, a
 * B-spline edge of a solid read from a file as a spline of that shape, and holds the curve on the edge; a second click
 * on the same edge adds nothing; a click that uses nothing says why by where it was clicked, and what to do instead.
 */
class UseEdgeToolTest {
    // A plate 40 wide and 5 thick, its far side a cubic bulging out, with an elliptical hole: read back from STEP.
    private val bulge = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
    )
    private val ellipse = { from: Double, to: Double ->
        conicArc(Vec3(20.0, 15.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0), from, to)
    }
    private val hole = ProfileLoop.Path(
        Vec2(26.0, 15.0),
        listOf(Segment.CurveTo(Vec2(14.0, 15.0), ellipse(0.0, PI)), Segment.CurveTo(Vec2(26.0, 15.0), ellipse(PI, 2 * PI))),
    ).let { if (it.isCounterclockwise) it.reversed() else it }
    private val outline = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(40.0, 0.0)),
            Segment.LineTo(Vec2(40.0, 30.0)),
            Segment.CurveTo(Vec2(0.0, 30.0), bulge),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )
    private val plate = Solids.extrude(Profile(outline, listOf(hole)), Frame.WORLD, 5.0, "plate").orThrow()
    private val text = StepExport.writeAssembly(
        "plate",
        listOf(StepPart("Plate", listOf(StepSolid("plate", plate)))),
        "2026-11-17T00:00:00",
    )

    private val part = Session(StepDocuments.read(text, "plate.step").document.parts.single(), "plate")
    private val workspace = Workspace(part)

    /** What the view says after a click that used nothing: why, by where it was clicked, and what to do instead. */
    private fun assertSays(why: String, at: Vec3?) {
        val refused = assertNotNull(part.view.refused, "a click that does nothing says why")
        assertTrue(why in refused.message && refused.fix != null, refused.message)
        at?.let { assertTrue(refused.at.single().distanceTo(it) < 1e-9, "said by the edge clicked") }
        assertTrue(refused.at.isNotEmpty(), "said where it was clicked")
    }

    @Test
    fun aClickOnABSplineEdgeDrawsItAsASplineOfItsShapeHeldOnTheEdge() {
        val (body, solid) = part.evaluation.solids.entries.single()
        // The bulging side and a half of the hole, along the top of the plate.
        val top = solid.edges.filter { it.curve is BSplineCurve && it.midpoint.z > 4.0 }
        val side = top.single { it.midpoint.y > 31.0 }
        val half = top.first { it.midpoint.y < 20.0 }
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        assertTrue(workspace.runKeys("U"), "U takes the tool")
        assertEquals(SketchTool.USE_EDGE, part.view.sketch.tool)
        var under: EdgeKey? = null
        val camera = Camera(Vec3(20.0, 15.0, 0.0), 200.0, -PI / 2, PI / 2)
        val pointer = SketchPointer(part, sketch, camera, 800 to 600, reach = 8f) { at ->
            under?.let { ModelHit.OnEdge(it.edge.midpoint, it) }
        }
        fun clickOn(edge: dittocad.kernel.topology.Edge) {
            under = EdgeKey(body.value, edge, emptySet())
            pointer.click(Offset(400f, 300f), adding = false)
        }
        clickOn(side)
        val definition = { (part.part.feature(sketch).definition as SketchFeature).sketch }
        val spline = definition().curves.filterIsInstance<SketchCurve.Spline>().single()
        assertEquals(1, definition().constraints.filterIsInstance<SketchConstraint.UsesEdge>().size, "held on the edge")
        val solved = part.evaluation.sketches.getValue(sketch)
        assertEquals(0, solved.freedom.count, "held whole")
        val shape = solved.geometry.splines.getValue(spline.id)
        val middle = shape.point((shape.from + shape.to) / 2)
        val onBulge = (0..400).minOf { bulge.point(it / 400.0).distanceTo(Vec3(middle.x, middle.y, 0.0)) }
        assertTrue(onBulge < 1e-3, "the bulging side's own shape, seen on the sketch's plane: $middle")
        clickOn(side)
        assertEquals(1, definition().curves.size, "the same edge again adds nothing")
        assertSays("uses it already", side.midpoint)
        // An upright edge of the plate is seen end on from the sketch's plane: it would be a point.
        val upright = solid.edges.first { kotlin.math.abs(it.startVertex.position.z - it.endVertex.position.z) > 4.0 }
        clickOn(upright)
        assertEquals(1, definition().curves.size)
        assertSays("seen end on", upright.midpoint)
        under = null
        pointer.click(Offset(400f, 300f), adding = false)
        assertSays("no edge of the model there", null)
        clickOn(half)
        val splines = definition().curves.filterIsInstance<SketchCurve.Spline>()
        assertEquals(2, splines.size)
        assertNull(part.view.refused, "used, what was said before is said no more")
        assertTrue(splines.any { it.weights != null }, "the hole's ellipse, written exactly")
    }

    @Test
    fun theOutlineOffsetOutKeepsTheSplinesShapeJoinsItsCornersRoundAndFollowsItsSize() {
        val (body, _) = part.evaluation.solids.entries.single()
        val top = part.evaluation.solids.getValue(body).faces.single { face ->
            (face.surface as? dittocad.kernel.geometry.Plane)?.let { kotlin.math.abs(it.frame.origin.z - 5.0) < 1e-9 } == true
        }
        part.newSketch(faceLink = dittocad.model.evaluation.linkTo(body, top.name))
        assertTrue(workspace.answerQuestion("Enter"))
        val sketch = checkNotNull(part.view.sketch.feature)
        val definition = { (part.part.feature(sketch).definition as SketchFeature).sketch }
        val solved = { part.evaluation.sketches.getValue(sketch) }
        val bulging = definition().curves.single {
            it is SketchCurve.Spline && solved().geometry.splines.getValue(it.id).point(0.5).y > 31.0
        }
        val outer = connected(definition(), SketchItem.Curve(bulging.id)).filterIsInstance<SketchItem.Curve>().map { it.id }.toSet()
        assertEquals(4, outer.size, "three sides and the bulge")
        part.editSketch(sketch) { it.offset(solved(), it.curves.filter { curve -> curve.id in outer }, at = OffsetDistance(2.0, "2 mm"))!! }
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
        assertEquals(0, solved().freedom.count, "held whole by the outline: ${solved().freedom.points}")
        // The bulge leaves its ends at an angle to the sides: its copy and theirs end apart, joined by an arc round each.
        val joints = definition().curves.filterIsInstance<SketchCurve.Arc>()
        assertEquals(2, joints.size, "${definition().curves}")
        val copy = definition().constraints.filterIsInstance<SketchConstraint.Offset>().single { it.from == bulging.id }.curve
        fun gap(distance: Double) {
            val (source, shape) = solved().geometry.splines.getValue(bulging.id) to solved().geometry.splines.getValue(copy)
            (0..20).map { shape.from + (shape.to - shape.from) * it / 20 }.forEach { t ->
                val p = shape.point(t)
                val off = source.point(source.parameter(p)).distanceTo(p)
                assertTrue(kotlin.math.abs(off - distance) < 1e-5, "$distance off the bulge, out: $off")
                assertTrue(p.y > source.point(source.parameter(p)).y, "out, away from the plate")
            }
            joints.forEach { assertTrue(kotlin.math.abs(solved().geometry.radii.getValue(it.id) - distance) < 1e-6) }
        }
        gap(2.0)
        val regions = solved().regions.orThrow()
        assertTrue(regions.size >= 3, "the plate's top, its hole, and the ring the offset bounds: ${regions.size}")
        val index = definition().constraints.indexOfFirst { it is SketchConstraint.Offset }
        part.editSketch(sketch) { it.resizedAt(index, "3 mm") }
        assertEquals(emptySet(), solved().conflicting)
        gap(3.0)
        // In from the corners the copies cross short of their ends: each is cut where it meets the next.
        part.undo()
        part.undo()
        part.editSketch(sketch) {
            it.offset(solved(), it.curves.filter { curve -> curve.id in outer }, inward = true, at = OffsetDistance(2.0, "2 mm"))!!
        }
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
        assertEquals(0, solved().freedom.count, "held whole: ${solved().freedom.points}")
        assertTrue(definition().curves.none { it is SketchCurve.Arc }, "no arcs: the copies meet")
        val inner = definition().constraints.filterIsInstance<SketchConstraint.Offset>().single { it.from == bulging.id }.curve
        val cut = definition().curves.single { it.id == inner } as SketchCurve.Spline
        assertTrue(cut.piece != null, "the bulge's copy cut short at both corners")
        val inside = solved().geometry.splines.getValue(inner)
        val source = solved().geometry.splines.getValue(bulging.id)
        (0..20).map { inside.from + (inside.to - inside.from) * it / 20 }.forEach { t ->
            val p = inside.point(t)
            assertTrue(kotlin.math.abs(source.point(source.parameter(p)).distanceTo(p) - 2.0) < 1e-5, "2 in from the bulge")
        }
        // Each cut end where the side's copy, 2 in from the side, meets it.
        val sides = definition().constraints.filterIsInstance<SketchConstraint.Offset>().filter {
            it.from != bulging.id
        }.map { it.curve }.toSet()
        cut.ends.forEach { end -> assertTrue(definition().curves.any { it.id in sides && end in it.ends }, "the copies share the corner") }
        val inIndex = definition().constraints.indexOfFirst { it is SketchConstraint.Offset }
        part.editSketch(sketch) { it.resizedAt(inIndex, "1 mm") }
        assertEquals(emptySet(), solved().conflicting, "resized, the cut ends follow: ${solved().problem}")
        val resized = solved().geometry.splines.getValue(inner)
        assertTrue(
            kotlin.math.abs(source.point(source.parameter(resized.point(resized.from))).distanceTo(resized.point(resized.from)) - 1.0) <
                1e-5,
        )
    }

    /** The bulge used from the edge, a line square across its middle, and the stretch from its start to the line trimmed. */
    private inner class Trimmed {
        val sketch: dittocad.model.document.FeatureId
        val shape: BSplineCurve
        val middle: Vec2
        val start: Vec2

        init {
            val (body, solid) = part.evaluation.solids.entries.single()
            val top = solid.faces.single { face ->
                (face.surface as? dittocad.kernel.geometry.Plane)?.let { kotlin.math.abs(it.frame.origin.z - 5.0) < 1e-9 } == true
            }
            part.newSketch(faceLink = dittocad.model.evaluation.linkTo(body, top.name))
            assertTrue(workspace.answerQuestion("Enter"))
            sketch = checkNotNull(part.view.sketch.feature)
            val bulging = definition().curves.single {
                it is SketchCurve.Spline && solved().geometry.splines.getValue(it.id).point(0.5).y > 31.0
            }
            // A line square across the bulge at its middle.
            shape = solved().geometry.splines.getValue(bulging.id)
            val (centre, runs) = shape.point((shape.from + shape.to) / 2) to shape.derivative((shape.from + shape.to) / 2)
            middle = Vec2(centre.x, centre.y)
            val across = Vec2(-runs.y, runs.x) * (10.0 / kotlin.math.hypot(runs.x, runs.y))
            part.editSketch(sketch) { drawn ->
                val (withA, a) = (middle + across).let { drawn.addingPoint(it.x, it.y) }
                val (withB, b) = (middle - across).let { withA.addingPoint(it.x, it.y) }
                withB.addingCurve { SketchCurve.Line(it, a, b) }.first
            }
            start = solved().geometry.points.getValue(bulging.ends.first())
            val at = shape.point(shape.from + (shape.to - shape.from) * 0.25).let { Vec2(it.x, it.y) }
            val piece = checkNotNull(trimPiece(definition(), solved(), bulging.id, at))
            part.editSketch(sketch) { it.trimmed(solved(), piece) }
        }

        fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

        fun solved() = part.evaluation.sketches.getValue(sketch)

        fun left() = definition().curves.filterIsInstance<SketchCurve.Spline>().single { it.piece != null }

        fun assertOnTheEdge(spline: SketchCurve.Spline) {
            val kept = solved().geometry.splines.getValue(spline.id)
            (0..20).map { kept.from + (kept.to - kept.from) * it / 20 }.forEach { t ->
                val p = kept.point(t)
                assertTrue(shape.point(shape.parameter(p)).distanceTo(p) < 1e-9, "the edge's own shape: $p")
            }
        }
    }

    @Test
    fun aSplineOnAnEdgeTrimmedKeepsThePieceOnTheEdge() {
        val trimmed = Trimmed()
        val solved = trimmed.solved()
        assertEquals(emptySet(), solved.conflicting, "${solved.problem}")
        val left = trimmed.left()
        assertTrue(trimmed.definition().constraints.any { it is SketchConstraint.UsesEdge && it.curve == left.id }, "still on the edge")
        trimmed.assertOnTheEdge(left)
        val ends = left.ends.map { solved.geometry.points.getValue(it) }
        assertTrue(ends.none { it.distanceTo(trimmed.start) < 1e-6 }, "the stretch from the bulge's start to the line is gone: $ends")
        assertTrue(ends.any { it.distanceTo(trimmed.middle) < 1e-9 }, "it ends where the line crosses it: $ends")
    }

    @Test
    fun aPieceOfAnEdgeExtendedRunsOnAlongTheEdgeAsFarAsItGoes() {
        val trimmed = Trimmed()
        val left = trimmed.left()
        val near = trimmed.middle + (trimmed.start - trimmed.middle) * 0.1
        val extension = assertIs<Extension.To>(extension(trimmed.definition(), trimmed.solved(), left.id, near))
        part.editSketch(trimmed.sketch) { it.extended(extension) }
        val solved = trimmed.solved()
        assertEquals(emptySet(), solved.conflicting, "${solved.problem}")
        val ends = left.ends.map { solved.geometry.points.getValue(it) }
        assertTrue(ends.any { it.distanceTo(trimmed.start) < 1e-9 }, "back to where the edge starts: $ends")
        trimmed.assertOnTheEdge(trimmed.definition().curves.filterIsInstance<SketchCurve.Spline>().single { it.id == left.id })
    }
}
