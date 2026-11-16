package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.MoveFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Volumes moved whole by a move element: rotated about a line, carried by three lengths, in the part's order. */
class MoveTest {
    private val block = BodyId("F1")

    // A 40 x 30 x 20 block from the origin.
    private val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun corners(evaluation: Evaluation, body: BodyId = block): Pair<Vec3, Vec3> {
        val points = evaluation.bodies.getValue(body).vertices.map { it.position }
        return Vec3(points.minOf { it.x }, points.minOf { it.y }, points.minOf { it.z }) to
            Vec3(points.maxOf { it.x }, points.maxOf { it.y }, points.maxOf { it.z })
    }

    private fun assertNear(expected: Vec3, actual: Vec3) = assertTrue(expected.distanceTo(actual) <= 1e-9, "$expected, not $actual")

    private fun moved(move: MoveFeature, on: Part = part) = on.adding("move", move).first

    @Test
    fun aMoveCarriesTheVolumeByItsLengthsKeepingItsFaces() {
        val evaluation = evaluate(moved(MoveFeature(listOf(block), by = listOf("5 mm", "-10 mm", "2.5 mm"))))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(5.0, -10.0, 2.5), low)
        assertNear(Vec3(45.0, 20.0, 22.5), high)
        assertTrue(evaluation.bodies.getValue(block).faces.any { it.name.value == "F1.top" }, "the top keeps its name")
    }

    @Test
    fun aQuarterTurnAboutZThroughACornerSwingsTheBlockRound() {
        val about = TurnAxis.Principal(Axis.Z, listOf("40 mm", "0 mm", "0 mm"))
        val evaluation = evaluate(moved(MoveFeature(listOf(block), about = about, angle = "90 deg")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(10.0, -40.0, 0.0), low)
        assertNear(Vec3(40.0, 0.0, 20.0), high)
        assertEquals(40.0 * 30.0 * 20.0, MassProperties.of(evaluation.bodies.getValue(block)).volume, 1e-6)
    }

    @Test
    fun aScaleGrowsAboutThePivotBeforeTheTurnAndTheCarry() {
        val pivot = listOf("40 mm", "30 mm", "0 mm")
        val evaluation = evaluate(moved(MoveFeature(listOf(block), by = listOf("0 mm", "0 mm", "5 mm"), pivot = pivot, scale = "0.5")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(20.0, 15.0, 5.0), low)
        assertNear(Vec3(40.0, 30.0, 15.0), high)
        assertEquals(20.0 * 15.0 * 10.0, MassProperties.of(evaluation.bodies.getValue(block)).volume, 1e-6)
        assertTrue(evaluation.bodies.getValue(block).faces.any { it.name.value == "F1.top" }, "the top keeps its name")
    }

    @Test
    fun aScaleOfNothingOrLessIsRefused() {
        val evaluation = Evaluator().evaluate(moved(MoveFeature(listOf(block), scale = "0")))
        assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
    }

    @Test
    fun theTurnComesBeforeTheCarry() {
        val evaluation = evaluate(moved(MoveFeature(listOf(block), by = listOf("100 mm", "0 mm", "0 mm"), angle = "180 deg")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(60.0, -30.0, 0.0), low)
        assertNear(Vec3(100.0, 0.0, 20.0), high)
    }

    @Test
    fun aTurnAboutAnEdgeOfTheVolumeFollowsTheEdge() {
        // The front bottom edge, along x at y = 0, z = 0: a quarter turn stands the block up behind or in front of it.
        val edge = TurnAxis.Edge(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0")))
        val evaluation = evaluate(moved(MoveFeature(listOf(block), about = edge, angle = "90 deg")))
        val (low, high) = corners(evaluation)
        assertEquals(0.0, low.x, 1e-9)
        assertEquals(40.0, high.x, 1e-9)
        assertEquals(20.0, high.y - low.y, 1e-9, "its height now lies along y")
        assertEquals(30.0, high.z - low.z, 1e-9, "its depth now stands along z")
    }

    @Test
    fun aCutMadeBeforeTheMoveMovesWithTheVolume() {
        val (withHole, _) = part.adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("5 mm"),
                "20 mm",
                origin = listOf("20 mm", "15 mm", "0 mm"),
                operation = Operation.Cut(),
            ),
        )
        val evaluation = evaluate(moved(MoveFeature(listOf(block), by = listOf("0 mm", "0 mm", "50 mm")), withHole))
        val volume = MassProperties.of(evaluation.bodies.getValue(block)).volume
        assertTrue(volume < 40.0 * 30.0 * 20.0 - 1000.0, "the hole went with it: $volume")
        assertNear(Vec3(0.0, 0.0, 50.0), corners(evaluation).first)
    }

    @Test
    fun aMoveIsSavedAndReadBackAsItWasWritten() {
        val written = moved(MoveFeature(listOf(block), by = listOf("width / 2", "0 mm", "1 mm"), angle = "30 deg"))
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single()
        assertEquals(written.features.last().definition, read.features.last().definition)
    }

    @Test
    fun aMoveOfAVolumeThatIsGoneSaysSo() {
        val evaluation = Evaluator().evaluate(moved(MoveFeature(listOf(BodyId("F9")), by = listOf("1 mm", "0 mm", "0 mm"))))
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("none of the volumes it moves" in failed.problem.said.toString(), failed.problem.said.toString())
    }
}
