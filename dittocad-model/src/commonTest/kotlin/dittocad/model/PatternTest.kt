package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Copies of a feature's volume along a line or round an axis, made as bodies or acting as the feature's own did. */
class PatternTest {
    private fun evaluate(part: Part, evaluator: Evaluator = Evaluator()): Evaluation = evaluator.evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun massOf(evaluation: Evaluation, id: BodyId) = MassProperties.of(evaluation.solids.getValue(id))

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")

    /** A 100 × 20 × 10 mm plate, and a 3 mm hole through its plane at [x], halfway across. */
    private fun plateWithHole(x: String = "10 mm"): Triple<Part, FeatureId, FeatureId> {
        val (plate, block) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "20 mm"), "10 mm"))
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "10 mm",
            origin = listOf(x, "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = plate.adding("hole", hole)
        return Triple(holed, block, cut)
    }

    /** A 10 mm cube with its corner at (20, 0, 0). */
    private fun cube(): Pair<Part, FeatureId> = Part().adding(
        "cube",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm")),
    )

    @Test
    fun aHoleRepeatedAlongALineCutsWhereEachCopyIsAndFollowsTheHolesEdits() {
        val (part, plate, hole) = plateWithHole()
        val (patterned, _) = part.adding("holes", PatternFeature(hole, Placement.Along(Axis.X, "20 mm"), "4", Operation.Cut()))
        val evaluator = Evaluator()
        // The source's own hole and three copies of it, at x = 10, 30, 50 and 70.
        assertNear(
            100.0 * 20.0 * 10.0 - 4 * PI * 3.0 * 3.0 * 10.0,
            massOf(evaluate(patterned, evaluator), BodyId(plate.value)).volume,
            "four holes",
        )
        val wider = patterned.updating(hole) { feature ->
            feature.copy(definition = (feature.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle("4 mm")))
        }
        assertNear(
            100.0 * 20.0 * 10.0 - 4 * PI * 4.0 * 4.0 * 10.0,
            massOf(evaluate(wider, evaluator), BodyId(plate.value)).volume,
            "widened",
        )
        // A hole beside the plate cuts nothing, so widening it changes no body; its copies in the plate still follow it.
        val (beside, besidePlate, outside) = plateWithHole(x = "-10 mm")
        val (copied, _) = beside.adding("holes", PatternFeature(outside, Placement.Along(Axis.X, "20 mm"), "4", Operation.Cut()))
        assertNear(
            100.0 * 20.0 * 10.0 - 3 * PI * 3.0 * 3.0 * 10.0,
            massOf(evaluate(copied, evaluator), BodyId(besidePlate.value)).volume,
            "three copies in the plate",
        )
        val widenedBeside = copied.updating(outside) { feature ->
            feature.copy(definition = (feature.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle("4 mm")))
        }
        assertNear(
            100.0 * 20.0 * 10.0 - 3 * PI * 4.0 * 4.0 * 10.0,
            massOf(evaluate(widenedBeside, evaluator), BodyId(besidePlate.value)).volume,
            "three widened copies",
        )
    }

    @Test
    fun bossesRepeatedAlongALineJoinThePlate() {
        val (plate, block) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "20 mm"), "10 mm"))
        val boss = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "5 mm",
            origin = listOf("90 mm", "10 mm", "10 mm"),
            operation = Operation.Add(),
        )
        val (bossed, source) = plate.adding("boss", boss)
        // A negative spacing steps against the axis: copies at x = 70, 50 and 30.
        val (part, _) = bossed.adding("bosses", PatternFeature(source, Placement.Along(Axis.X, "-20 mm"), "4", Operation.Add()))
        val mass = massOf(evaluate(part), BodyId(block.value))
        assertNear(100.0 * 20.0 * 10.0 + 4 * PI * 3.0 * 3.0 * 5.0, mass.volume, "four bosses")
        // Each boss's centroid is 2.5 mm above the plate's top, at y = 10 and x = 90, 70, 50 and 30.
        val moment = Vec3(50.0, 10.0, 5.0) * (100.0 * 20.0 * 10.0) + Vec3(60.0, 10.0, 12.5) * (4 * PI * 3.0 * 3.0 * 5.0)
        assertNear(moment / mass.volume, mass.centroid, "centroid")
    }

    @Test
    fun copiesRoundAWholeTurnShareItEvenlyAndRoundLessTheLastLandsAtItsEnd() {
        val (part, source) = cube()
        val (whole, pattern) = part.adding("ring", PatternFeature(source, Placement.Around(Axis.Z), "6"))
        val evaluation = evaluate(whole)
        assertEquals(6, evaluation.bodies.size, "the cube and five copies")
        (2..6).forEach { place ->
            val turned = PI / 3 * (place - 1)
            val expected = Vec3(25.0 * cos(turned) - 5.0 * sin(turned), 25.0 * sin(turned) + 5.0 * cos(turned), 5.0)
            val copy = BodyId.of(pattern, "$place")
            assertNear(expected, massOf(evaluation, copy).centroid, "copy $place")
            assertNear(1000.0, massOf(evaluation, copy).volume, "copy $place's volume")
            val names = evaluation.solids.getValue(copy).faces.map { it.name.value }
            assertTrue(
                names.all {
                    it.startsWith("${pattern.value}.$place.${source.value}.")
                },
                "named for the pattern, its place and the source: $names",
            )
        }
        val (quarter, spread) = part.adding("arc", PatternFeature(source, Placement.Around(Axis.Z, angle = "90 deg"), "3"))
        val quartered = evaluate(quarter)
        // Turned 45°: (25 cos 45° − 5 sin 45°, 25 sin 45° + 5 cos 45°).
        assertNear(Vec3(20.0 / sqrt(2.0), 30.0 / sqrt(2.0), 5.0), massOf(quartered, BodyId.of(spread, "2")).centroid, "halfway")
        assertNear(Vec3(-5.0, 25.0, 5.0), massOf(quartered, BodyId.of(spread, "3")).centroid, "at the end of the quarter turn")
        // About an axis through (20, 0, 0) along y, a half turn lands the cube on the other side of that line.
        val (flipped, over) = part.adding(
            "over",
            PatternFeature(source, Placement.Around(Axis.Y, listOf("20 mm", "0 mm", "0 mm"), "180 deg"), "2"),
        )
        assertNear(Vec3(15.0, 5.0, -5.0), massOf(evaluate(flipped), BodyId.of(over, "2")).centroid, "turned over")
    }

    @Test
    fun aCountNotAWholeNumberFromTwoAndASourceThatMadeNothingAreProblemsAndAPatternReadsBackAsWritten() {
        val (part, source) = cube()
        listOf(
            "1" to "not a whole number from 2",
            "2.5" to "not a whole number from 2",
            "1001" to "not a whole number from 2",
        ).forEach { (count, said) ->
            val (patterned, pattern) = part.adding("copies", PatternFeature(source, Placement.Along(), count))
            val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(patterned).outcomes[pattern]).problem
            assertTrue(said in problem.message, problem.message)
        }
        val (measured, wrong) = part.adding("copies", PatternFeature(source, Placement.Along(), "10 mm"))
        assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(measured).outcomes[wrong], "a count with a unit")
        val (sketched, sketch) = Part().adding("sketch", SketchFeature(SketchDefinition()))
        val (empty, pattern) = sketched.adding("copies", PatternFeature(sketch, Placement.Along(), "3"))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(empty).outcomes[pattern]).problem
        assertTrue("made nothing to repeat" in problem.message, problem.message)
        val (written, _) = part.adding(
            "copies",
            PatternFeature(source, Placement.Around(Axis.Y, listOf("1 mm", "2 mm", "3 mm"), "90 deg"), "3", Operation.Cut()),
        )
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single(), "reads back as written")
    }

    @Test
    fun aRectangularPatternRepeatsItsRowAcrossAndFollowsTheCubesEdits() {
        val (part, cube) = cube()
        val grid = PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3", across = Across(Axis.Y, "15 mm", "2"))
        val (patterned, pattern) = part.adding("grid", grid)
        val evaluation = evaluate(patterned)
        // The source, two copies along X, then a row of three 15 mm across: five copies.
        val copies = (2..6).map { BodyId.of(pattern, "$it") }
        assertEquals(setOf(BodyId.of(cube)) + copies, evaluation.bodies.keys)
        val corners = copies.map { evaluation.bodies.getValue(it).bounds.min }
        val expected =
            listOf(Vec3(40.0, 0.0, 0.0), Vec3(60.0, 0.0, 0.0), Vec3(20.0, 15.0, 0.0), Vec3(40.0, 15.0, 0.0), Vec3(60.0, 15.0, 0.0))
        expected.zip(corners).forEach { (want, got) -> assertNear(want, got, "a copy's corner") }
        val taller = patterned.updating(cube) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "25 mm")) }
        copies.forEach { assertNear(2500.0, massOf(evaluate(taller), it).volume, "every copy follows the cube") }
        val saved = Document.of(patterned)
        assertEquals(saved, DocumentFormat.decode(DocumentFormat.encode(saved)), "the second direction is saved")
    }

    @Test
    fun moreRowsThanCopiesAllowIsAProblem() {
        val (part, cube) = cube()
        val (patterned, pattern) = part.adding(
            "grid",
            PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3", across = Across(Axis.Y, "15 mm", "1000")),
        )
        val outcome = Evaluator().evaluate(patterned).outcomes.getValue(pattern)
        assertIs<FeatureOutcome.Failed>(outcome)
        assertTrue("count across" in outcome.problem.message, outcome.problem.message)
    }
}
