package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.geometry.offsetInPlane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.outlineOf
import dittocad.model.evaluation.solveSketch
import dittocad.model.evaluation.splineOf
import dittocad.model.evaluation.unlinking
import dittocad.model.evaluation.using
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A sketch on a solid read from a file uses every edge of the face it is on as it is (priority 3, sketching on imported
 * B-spline geometry): a B-spline side and an elliptical hole become splines of their own shape, true curves, not lines
 * through points of them, and the face's outline extrudes as the face would.
 */
class UsedSplineEdgesTest {
    // A plate 40 wide, its far side a cubic bulging out, with an elliptical hole 12 by 6 across: read back from STEP.
    private val bulge = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
    )
    private val hole = ProfileLoop.Path(
        Vec2(26.0, 15.0),
        listOf(
            Segment.CurveTo(Vec2(14.0, 15.0), conicArc(Vec3(20.0, 15.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0), 0.0, PI)),
            Segment.CurveTo(Vec2(26.0, 15.0), conicArc(Vec3(20.0, 15.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0), PI, 2 * PI)),
        ),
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

    /** The plate's top used whole in a sketch and raised 5: the part, the plate's body, the sketch and the extrusion. */
    private class Raised(val part: Part, val body: BodyId, val sketch: FeatureId, val extrusion: FeatureId)

    private fun raised(): Raised {
        val part = StepDocuments.read(text, "plate.step").document.parts.single()
        val body = BodyId.of(part.features.single().id)
        val evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }
        val top = evaluation.bodies.getValue(body).faces.single { face ->
            (face.surface as? Plane)?.let { abs(it.frame.origin.z - 5.0) < 1e-9 } == true
        }
        val link = linkTo(body, top.name)
        val (sketched, sketch) = part.adding("sketch", SketchFeature(SketchDefinition(faceLink = link)))
        val placed = Evaluator().evaluate(sketched).also { assertEquals(emptyList(), it.problems) }
        val frame = assertNotNull(placed.sketches[sketch]).frame
        val using = SketchDefinition(faceLink = link).using(outlineOf(link, placed.bodies), frame)
        assertEquals(0, using.unusable, "every edge is used")
        val splines = using.sketch.curves.filterIsInstance<SketchCurve.Spline>()
        assertTrue(
            splines.size >= 3,
            "the bulging side and the hole's halves are splines: ${using.sketch.curves.map {
                it::class.simpleName
            }}",
        )
        assertTrue(splines.any { it.weights != null }, "the hole's ellipse is written exactly, as a rational spline")
        val (raised, extrusion) = sketched.updating(sketch) { it.copy(definition = SketchFeature(using.sketch)) }
            .adding("raised", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"))
        return Raised(raised, body, sketch, extrusion)
    }

    private val plateVolume = MassProperties.of(plate).volume

    @Test
    fun anImportedPlatesTopWithASplineSideAndAnEllipticalHoleIsUsedWholeAndExtrudes() {
        val raised = raised()
        val made = Evaluator().evaluate(raised.part).also { assertEquals(emptyList(), it.problems) }
        assertEquals(0, assertNotNull(made.sketches[raised.sketch]).freedom.count, "held on the edges")
        val volume = MassProperties.of(made.bodies.getValue(BodyId.of(raised.extrusion))).volume
        assertTrue(abs(volume - plateVolume) < 1e-6 * plateVolume, "the top extrudes as the plate does: $volume, $plateVolume")
    }

    /**
     * The plate edited before the sketch, as the imported solid's own edits do: its near side pushed out 5, then its hole
     * filled. The outline follows the side out; the hole's curves stay where they were, and the sketch says its edges are gone.
     */
    @Test
    fun theUsedOutlineFollowsTheImportedSolidsEditsAndSaysWhatIsGone() {
        val raised = raised()
        val (sketch, extrusion) = raised.sketch to raised.extrusion
        val faces = Evaluator().evaluate(raised.part).bodies.getValue(raised.body).faces
        val near = faces.single { face ->
            (face.surface as? Plane)?.frame?.let { abs(it.origin.y) < 1e-9 && abs(it.z.y + 1) < 1e-9 } == true
        }
        val holeFaces = faces.filter { face -> face.surface !is Plane && face.edges.all { it.midpoint.y < 25.0 } }
        assertEquals(1, holeFaces.size, "the hole's halves, read as one wall")
        val later = raised.part.copy(
            features = raised.part.features.map {
                if (it.id == sketch ||
                    it.id == extrusion
                ) {
                    it.copy(priority = it.priority + EDITS)
                } else {
                    it
                }
            },
        )
        val first = raised.part.features.first().priority
        val (moved, _) = later.adding("pushed", FaceMoveFeature(FaceReference(near.name.value), "5 mm"), priority = first + 1)
        val after = Evaluator().evaluate(moved).also { assertEquals(emptyList(), it.problems) }
        assertEquals(0, assertNotNull(after.sketches[sketch]).freedom.count, "still held on the edges")
        val grown = MassProperties.of(after.bodies.getValue(BodyId.of(extrusion))).volume
        assertTrue(abs(grown - (plateVolume + 40.0 * 5.0 * 5.0)) < 1e-5 * plateVolume, "the outline followed the side out: $grown")
        // The hole filled, its edges are gone: the sketch says so of its curves, and keeps them where they were.
        val (filled, _) = moved.adding("filled", FaceDeleteFeature(holeFaces.map { FaceReference(it.name.value) }), priority = first + 2)
        val gone = Evaluator().evaluate(filled)
        val said = gone.problems.map { it.message }
        assertTrue(
            said.isNotEmpty() && said.all { "is no longer in the model, so the curve stays where it was" in it } &&
                gone.problems.all { it.fix != null && it.feature == sketch },
            "$said",
        )
        val kept = MassProperties.of(gone.bodies.getValue(BodyId.of(extrusion))).volume
        assertTrue(abs(kept - grown) < 1e-5 * plateVolume, "its hole kept where it was: $kept")
    }

    @Test
    fun aSplineUnlinkedKeepsItsShapeMovesWholeAndReadsBackAsWritten() {
        var sketch = SketchDefinition()
        val (withStart, start) = sketch.addingPoint(40.0, 30.0)
        val (withEnd, end) = withStart.addingPoint(0.0, 30.0)
        val (withSpline, spline) = withEnd.addingCurve { splineOf(it, start, end, bulge) }
        sketch = withSpline.constrained(SketchConstraint.HorizontalDistance(dittocad.model.document.SketchPointId.ORIGIN, start, "50 mm"))
            .constrained(SketchConstraint.VerticalDistance(dittocad.model.document.SketchPointId.ORIGIN, start, "30 mm"))
        val solve = solveSketch(sketch, emptyMap())
        assertEquals(0, solve.freedom.count, "its start held, it is held whole")
        assertTrue(
            solve.geometry.points.getValue(end).distanceTo(Vec2(10.0, 30.0)) < 1e-9,
            "its end moved with it: ${solve.geometry.points[end]}",
        )
        val shape = solve.geometry.splines.getValue(spline)
        assertTrue(shape.point(0.5).distanceTo(bulge.point(0.5) + Vec3(10.0, 0.0, 0.0)) < 1e-9, "the same shape, moved")
        val unlinked = sketch.unlinking(setOf(spline), solve.geometry)
        val part = Part().adding("curve", SketchFeature(unlinked)).first
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single())
    }

    @Test
    fun aSplinesOffsetStandsItsDistanceOffItAndFollowsItAndItsSize() {
        val origin = dittocad.model.document.SketchPointId.ORIGIN
        val (withStart, start) = SketchDefinition().addingPoint(40.0, 30.0)
        val (withEnd, end) = withStart.addingPoint(0.0, 30.0)
        val (withSpline, spline) = withEnd.addingCurve { splineOf(it, start, end, bulge) }
        // Drawn 2 in, towards the plate: the bulge runs from right to left, so in is to its left.
        val drawn = bulge.offsetInPlane(2.0, Vec3.Z, 1e-6)
        val (withCopyStart, copyStart) = withSpline.addingPoint(drawn.point(drawn.from).x, drawn.point(drawn.from).y)
        val (withCopyEnd, copyEnd) = withCopyStart.addingPoint(drawn.point(drawn.to).x, drawn.point(drawn.to).y)
        val (withCopy, copy) = withCopyEnd.addingCurve { splineOf(it, copyStart, copyEnd, drawn) }
        val offset = withCopy.constrained(SketchConstraint.Offset(copy, spline, "2 mm"))
            .constrained(SketchConstraint.HorizontalDistance(origin, start, "50 mm"))
            .constrained(SketchConstraint.VerticalDistance(origin, start, "30 mm"))
        fun standsOff(sketch: SketchDefinition, distance: Double) {
            val solve = solveSketch(sketch, emptyMap())
            assertEquals(emptySet(), solve.conflicting)
            assertEquals(0, solve.freedom.count, "the offset held whole by what it copies")
            val (source, shape) = solve.geometry.splines.getValue(spline) to solve.geometry.splines.getValue(copy)
            (0..50).map { shape.from + (shape.to - shape.from) * it / 50 }.forEach { t ->
                val p = shape.point(t)
                val gap = source.point(source.parameter(p)).distanceTo(p)
                assertTrue(abs(gap - distance) < 1e-5, "$distance off the spline moved 10 across: $gap at $t")
            }
            // Each end square off the spline's, to its left: the bulge leaves its start towards (28, 38) and comes in to
            // its end from (12, 34).
            val left = { runs: Vec2 -> Vec2(-runs.y, runs.x) * (distance / runs.length) }
            val ends = listOf(copyStart, copyEnd).map { solve.geometry.points.getValue(it) }
            val (startAt, endAt) = Vec2(50.0, 30.0) + left(Vec2(-12.0, 8.0)) to Vec2(10.0, 30.0) + left(Vec2(-12.0, -4.0))
            assertTrue(ends[0].distanceTo(startAt) < 1e-6, "its start square in from the spline's: ${ends[0]}, not $startAt")
            assertTrue(ends[1].distanceTo(endAt) < 1e-6, "and its end: ${ends[1]}, not $endAt")
        }
        standsOff(offset, 2.0)
        standsOff(
            offset.copy(
                constraints = offset.constraints.map {
                    if (it is SketchConstraint.Offset) it.copy(value = "3 mm") else it
                },
            ),
            3.0,
        )
    }

    @Test
    fun aPointHeldOnASplineStaysOnItAsTheSplineMoves() {
        val (withStart, start) = SketchDefinition().addingPoint(40.0, 30.0)
        val (withEnd, end) = withStart.addingPoint(0.0, 30.0)
        val (withSpline, spline) = withEnd.addingCurve { splineOf(it, start, end, bulge) }
        val (withPoint, point) = withSpline.addingPoint(20.0, 40.0)
        val origin = dittocad.model.document.SketchPointId.ORIGIN
        val held = withPoint.constrained(SketchConstraint.OnCurve(point, spline))
            .constrained(SketchConstraint.HorizontalDistance(origin, start, "50 mm"))
            .constrained(SketchConstraint.VerticalDistance(origin, start, "30 mm"))
            .constrained(SketchConstraint.HorizontalDistance(origin, point, "30 mm"))
        val solve = solveSketch(held, emptyMap())
        assertEquals(emptySet(), solve.conflicting)
        assertEquals(0, solve.freedom.count, "across held, the point can only be where the spline is")
        val at = solve.geometry.points.getValue(point)
        val shape = solve.geometry.splines.getValue(spline)
        val nearest = shape.point(shape.parameter(Vec3(at.x, at.y, 0.0)))
        assertTrue(nearest.distanceTo(Vec3(at.x, at.y, 0.0)) < 1e-7, "on the spline moved 10 across: $at")
        assertTrue(abs(at.x - 30.0) < 1e-9 && at.y > 30.0, "on its bulge: $at")
    }
}

// How far after the imported solid's own edits the sketch and its extrusion are put.
private const val EDITS = 10
