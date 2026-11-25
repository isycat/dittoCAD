package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Sketches drawn roughly, held in shape by their constraints, and swept into bodies. */
class SketchTest {
    /** A rectangle drawn roughly with its corner on the origin, `width` wide and 20 mm high, with a circle inside it. */
    private fun plate(withHole: Boolean = true): SketchDefinition {
        val drawn = listOf(0.4 to -0.3, 41.0 to 1.0, 39.0 to 21.0, -1.0 to 19.0)
        val withPoints = drawn.fold(SketchDefinition() to emptyList<SketchPointId>()) { (sketch, ids), (x, y) ->
            sketch.addingPoint(x, y).let { (next, id) -> next to ids + id }
        }
        val (points, corners) = withPoints
        val (withLines, lines) = (0 until 4).fold(points to emptyList<dittocad.model.document.SketchCurveId>()) { (sketch, ids), side ->
            sketch.addingCurve { SketchCurve.Line(it, corners[side], corners[(side + 1) % 4]) }.let { (next, id) -> next to ids + id }
        }
        val outline = listOf(
            SketchConstraint.Coincident(SketchPointId.ORIGIN, corners[0]),
            SketchConstraint.Horizontal(lines[0]),
            SketchConstraint.Horizontal(lines[2]),
            SketchConstraint.Vertical(lines[1]),
            SketchConstraint.Vertical(lines[3]),
            SketchConstraint.HorizontalDistance(corners[0], corners[1], "width"),
            SketchConstraint.VerticalDistance(corners[1], corners[2], "20 mm"),
        ).fold(withLines, SketchDefinition::constrained)
        if (!withHole) return outline
        val (withCentre, centre) = outline.addingPoint(21.0, 9.0)
        val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, centre, 4.0) }
        return listOf(
            SketchConstraint.Radius(circle, "5 mm"),
            SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, centre, "width / 2"),
            SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, centre, "10 mm"),
        ).fold(withCircle, SketchDefinition::constrained)
    }

    private fun document(sketch: SketchDefinition, distance: String = "10 mm"): Part = Part()
        .withParameter("width", "40 mm")
        .adding("outline", SketchFeature(sketch)).first
        .adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(FeatureId("F1")), distance)).first

    private fun volume(document: Part) = MassProperties.of(Evaluator().evaluate(document).bodies.getValue(BodyId("F2"))).volume

    @Test
    fun aRoughlyDrawnSketchSolvesToItsConstraintsAndSweepsItsRegion() {
        val evaluation = Evaluator().evaluate(document(plate()))
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val solved = evaluation.sketches.getValue(FeatureId("F1"))
        assertEquals(0, solved.freedom.count, "fully defined")
        assertEquals(emptySet(), solved.freedom.points)
        assertNear(
            40.0 * 20.0 * 10.0 - PI * 25.0 * 10.0,
            MassProperties.of(evaluation.bodies.getValue(BodyId("F2"))).volume,
            "the plate less its hole",
        )
        assertIs<FeatureOutcome.Done>(evaluation.outcomes[FeatureId("F1")])
    }

    @Test
    fun aParameterTheSketchReadsChangesTheBodyThatSweepsIt() {
        assertNear(60.0 * 20.0 * 10.0 - PI * 250.0, volume(document(plate()).withParameter("width", "60 mm")), "60 wide")
    }

    @Test
    fun aSketchOnAnotherPlaneSweepsAlongThatPlanesNormal() {
        val sketch = plate(withHole = false).copy(plane = SketchPlane.XZ, origin = listOf("0 mm", "5 mm", "0 mm"))
        val evaluation = Evaluator().evaluate(document(sketch))
        val bounds = evaluation.bodies.getValue(BodyId("F2")).bounds
        assertTrue(bounds.min.distanceTo(Vec3(0.0, -5.0, 0.0)) < 1e-9 && bounds.max.distanceTo(Vec3(40.0, 5.0, 20.0)) < 1e-9, "$bounds")
    }

    @Test
    fun aConflictNamesItsConstraintsAndTheSweepWaitsForIt() {
        val conflicted = plate(
            withHole = false,
        ).constrained(SketchConstraint.HorizontalDistance(SketchPointId("P4"), SketchPointId("P3"), "30 mm"))
        val evaluation = Evaluator().evaluate(document(conflicted))
        val sketch = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F1")]).problem
        assertTrue(sketch.message.contains("#6") && sketch.message.contains("#8"), sketch.message)
        val plate = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F2")]).problem
        assertTrue(plate.message.contains("cannot all hold"), plate.message)
    }

    @Test
    fun aSizeWithNoFiniteValueIsAProblemOfWhatReadsIt() {
        val negative = "sqrt(0 mm * 1 mm - 1 mm * 1 mm)"
        val sketched = Evaluator().evaluate(document(plate(withHole = false)).withParameter("width", negative))
        val sketch = assertIs<FeatureOutcome.Failed>(sketched.outcomes[FeatureId("F1")]).problem
        assertTrue("has no finite value" in sketch.message, sketch.message)
        val swept = Evaluator().evaluate(document(plate(withHole = false), distance = negative))
        val plate = assertIs<FeatureOutcome.Failed>(swept.outcomes[FeatureId("F2")]).problem
        assertTrue("has no finite value" in plate.message, plate.message)
    }

    @Test
    fun anOpenSketchSaysWhereItIsOpen() {
        val open = plate(withHole = false).let { sketch ->
            val last = sketch.curves.last().id
            sketch.copy(
                curves = sketch.curves.dropLast(1),
                constraints = sketch.constraints.filterNot {
                    it ==
                        SketchConstraint.Vertical(last)
                },
            )
        }
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(document(open)).outcomes[FeatureId("F2")]).problem
        assertTrue(problem.message.startsWith("the drawing is open"), problem.message)
        assertEquals(1, problem.at.size)
    }

    @Test
    fun anUnchangedSketchIsNotSolvedAgain() {
        val evaluator = Evaluator()
        val document = document(plate())
        evaluator.evaluate(document)
        val before = evaluator.computations
        evaluator.evaluate(document.updating(FeatureId("F2")) { it.copy(name = "base") })
        assertEquals(before, evaluator.computations)
        evaluator.evaluate(document.withParameter("width", "50 mm"))
        assertEquals(before + 2, evaluator.computations, "the sketch, then the body that sweeps it")
    }

    /** A plate `thickness` thick and a boss sketched on its top face, joined to it. */
    private fun bossOnTop(face: String = "F1.top"): Part {
        val (withCentre, centre) = SketchDefinition(face = FaceReference(face)).addingPoint(19.0, 11.0)
        val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, centre, 4.0) }
        val disc = listOf(
            SketchConstraint.Radius(circle, "5 mm"),
            SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, centre, "20 mm"),
            SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, centre, "10 mm"),
        ).fold(withCircle, SketchDefinition::constrained)
        return Part()
            .withParameter("thickness", "8 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "thickness")).first
            .adding("boss sketch", SketchFeature(disc)).first
            .adding(
                "boss",
                ExtrudeFeature(ProfileDefinition.Sketched(FeatureId("F2")), "10 mm", operation = Operation.Add()),
            ).first
    }

    @Test
    fun aSketchOnAFaceFollowsTheFaceAsThePartChanges() {
        val evaluation = Evaluator().evaluate(bossOnTop())
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val plate = evaluation.bodies.getValue(BodyId("F1"))
        assertNear(40.0 * 20.0 * 8.0 + PI * 25.0 * 10.0, MassProperties.of(plate).volume, "the plate with its boss")
        assertTrue(abs(plate.bounds.max.z - 18.0) < 1e-9, "the boss stands on the top: ${plate.bounds}")
        val thicker = Evaluator().evaluate(bossOnTop().withParameter("thickness", "12 mm"))
        assertTrue(abs(thicker.bodies.getValue(BodyId("F1")).bounds.max.z - 22.0) < 1e-9, "and moves up with it")
        assertTrue(abs(thicker.sketches.getValue(FeatureId("F2")).frame.origin.z - 12.0) < 1e-9)
        assertEquals(Vec3.Z, thicker.sketches.getValue(FeatureId("F2")).frame.z, "its normal points out of the plate")
    }

    @Test
    fun aSketchWhoseFaceIsGoneSaysSoAndSoDoesWhatSweepsIt() {
        val evaluation = Evaluator().evaluate(bossOnTop(face = "F9.top"))
        val sketch = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F2")]).problem
        assertTrue(sketch.message.startsWith("the face it is drawn on, top, is not there"), sketch.message)
        val boss = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F3")]).problem
        assertTrue(boss.message.contains("\"boss sketch\" is drawn on, top,"), boss.message)
    }

    private fun assertNear(expected: Double, actual: Double, what: String) {
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "$what: expected $expected, got $actual")
    }

    @Test
    fun roundsTouchingInsideOneAnotherExactlyStayWhereTheyAreDrawn() {
        // A circle of 2 mm touching an arc of 10 mm from inside it: their centres exactly the difference of the radii apart.
        val (withCentre, centre) = SketchDefinition().addingPoint(0.0, 0.0)
        val (withEnds, ends) = listOf(10.0 to 0.0, 0.0 to 10.0).fold(withCentre to emptyList<SketchPointId>()) { (sketch, ids), (x, y) ->
            sketch.addingPoint(x, y).let { (next, id) -> next to ids + id }
        }
        val (withArc, arc) = withEnds.addingCurve { SketchCurve.Arc(it, centre, ends[0], ends[1], 10.0) }
        val inner = 8.0 * kotlin.math.sqrt(0.5)
        val (withSmall, small) = withArc.addingPoint(inner, inner)
        val (withCircle, circle) = withSmall.addingCurve { SketchCurve.Circle(it, small, 2.0) }
        val sketch = listOf(
            SketchConstraint.Coincident(SketchPointId.ORIGIN, centre),
            SketchConstraint.Radius(arc, "10 mm"),
            SketchConstraint.Radius(circle, "2 mm"),
            SketchConstraint.RoundsTouching(arc, circle),
        ).fold(withCircle, SketchDefinition::constrained)
        val solved = dittocad.model.evaluation.solveSketch(sketch, emptyMap()).geometry.points.getValue(small)
        assertTrue(abs(solved.x - inner) <= 1e-9 && abs(solved.y - inner) <= 1e-9, "still inside, touching: $solved")
    }
}
