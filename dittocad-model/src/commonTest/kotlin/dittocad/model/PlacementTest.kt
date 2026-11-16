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
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where volumes stand: a value of the feature that made them, never an element of its own (owner, 2026-11-16) — grown
 * about a pivot, rotated about a line and carried by three lengths from where its own numbers made them.
 */
class PlacementTest {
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

    private fun moved(placement: VolumePlacement, on: Part = part) = on.updating(block.creator) { it.copy(placement = placement) }

    @Test
    fun aMoveCarriesTheVolumeByItsLengthsKeepingItsFaces() {
        val evaluation = evaluate(moved(VolumePlacement(by = listOf("5 mm", "-10 mm", "2.5 mm"))))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(5.0, -10.0, 2.5), low)
        assertNear(Vec3(45.0, 20.0, 22.5), high)
        assertTrue(evaluation.bodies.getValue(block).faces.any { it.name.value == "F1.top" }, "the top keeps its name")
    }

    @Test
    fun aQuarterTurnAboutZThroughACornerSwingsTheBlockRound() {
        val about = TurnAxis.Principal(Axis.Z, listOf("40 mm", "0 mm", "0 mm"))
        val evaluation = evaluate(moved(VolumePlacement(about = about, angle = "90 deg")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(10.0, -40.0, 0.0), low)
        assertNear(Vec3(40.0, 0.0, 20.0), high)
        assertEquals(40.0 * 30.0 * 20.0, MassProperties.of(evaluation.bodies.getValue(block)).volume, 1e-6)
    }

    @Test
    fun aScaleGrowsAboutThePivotBeforeTheTurnAndTheCarry() {
        val pivot = listOf("40 mm", "30 mm", "0 mm")
        val evaluation = evaluate(moved(VolumePlacement(by = listOf("0 mm", "0 mm", "5 mm"), pivot = pivot, scale = "0.5")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(20.0, 15.0, 5.0), low)
        assertNear(Vec3(40.0, 30.0, 15.0), high)
        assertEquals(20.0 * 15.0 * 10.0, MassProperties.of(evaluation.bodies.getValue(block)).volume, 1e-6)
        assertTrue(evaluation.bodies.getValue(block).faces.any { it.name.value == "F1.top" }, "the top keeps its name")
    }

    @Test
    fun aScaleOfNothingOrLessIsRefused() {
        val evaluation = Evaluator().evaluate(moved(VolumePlacement(scale = "0")))
        assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
    }

    @Test
    fun theTurnComesBeforeTheCarry() {
        val evaluation = evaluate(moved(VolumePlacement(by = listOf("100 mm", "0 mm", "0 mm"), angle = "180 deg")))
        val (low, high) = corners(evaluation)
        assertNear(Vec3(60.0, -30.0, 0.0), low)
        assertNear(Vec3(100.0, 0.0, 20.0), high)
    }

    @Test
    fun aTurnAboutAnEdgeOfTheVolumeFollowsTheEdge() {
        // The front bottom edge, along x at y = 0, z = 0: a quarter turn stands the block up behind or in front of it.
        val edge = TurnAxis.Edge(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0")))
        val evaluation = evaluate(moved(VolumePlacement(about = edge, angle = "90 deg")))
        val (low, high) = corners(evaluation)
        assertEquals(0.0, low.x, 1e-9)
        assertEquals(40.0, high.x, 1e-9)
        assertEquals(20.0, high.y - low.y, 1e-9, "its height now lies along y")
        assertEquals(30.0, high.z - low.z, 1e-9, "its depth now stands along z")
    }

    @Test
    fun aCutMadeInTheVolumeMovesWithItWhereverItsOwnNumbersPutIt() {
        // Owner, 2026-11-16, in the exe: the plate moved without its through hole. The volume moves whole.
        val (withHole, _) = moved(VolumePlacement(by = listOf("0 mm", "0 mm", "50 mm"))).adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("5 mm"),
                "20 mm",
                origin = listOf("20 mm", "15 mm", "0 mm"),
                operation = Operation.Cut(),
            ),
        )
        val evaluation = evaluate(withHole)
        val volume = MassProperties.of(evaluation.bodies.getValue(block)).volume
        assertTrue(volume < 40.0 * 30.0 * 20.0 - 1000.0, "the hole went with it: $volume")
        assertNear(Vec3(0.0, 0.0, 50.0), corners(evaluation).first)
    }

    @Test
    fun aPlacementIsSavedAndReadBackAsItWasWritten() {
        val written = moved(VolumePlacement(by = listOf("width / 2", "0 mm", "1 mm"), angle = "30 deg"))
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single()
        assertEquals(written.features.single().placement, read.features.single().placement)
    }

    @Test
    fun aMoveElementOfAnOlderFileIsFoldedIntoThePlacementOfWhatItMoved() {
        val text = """
            {"format":"dittocad","version":81,"parts":[{"id":"P1","name":"Part 1","nextFeature":3,"features":[
              {"id":"F1","name":"block","definition":{"kind":"extrude",
                "profile":{"kind":"rectangle","width":"40 mm","height":"30 mm"},"distance":"20 mm"}},
              {"id":"F2","name":"Move","definition":{"kind":"move","bodies":["F1"],"by":["5 mm","0 mm","0 mm"]}}
            ]}]}
        """.trimIndent()
        val read = DocumentFormat.decode(text).parts.single()
        assertEquals(listOf("F1"), read.features.map { it.id.value }, "no move element is left")
        assertEquals(listOf("5 mm", "0 mm", "0 mm"), read.features.single().placement?.by)
        assertNear(Vec3(5.0, 0.0, 0.0), corners(evaluate(read)).first)
    }
}
