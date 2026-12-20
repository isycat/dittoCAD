package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where a volume stands: one location and one rotation, each a value of the feature that makes it, never an element of
 * its own (owner, 2026-11-18). It is turned,
 * X then Y then Z, and grown about its own origin, which then stands at its location.
 */
class LocationTest {
    private val block = BodyId("F1")

    // A 40 x 30 x 20 block from the origin.
    private val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun corners(evaluation: Evaluation, body: BodyId = block): Pair<Vec3, Vec3> {
        val points = evaluation.solids.getValue(body).vertices.map { it.position }
        return Vec3(points.minOf { it.x }, points.minOf { it.y }, points.minOf { it.z }) to
            Vec3(points.maxOf { it.x }, points.maxOf { it.y }, points.maxOf { it.z })
    }

    private fun assertNear(expected: Vec3, actual: Vec3) = assertTrue(expected.distanceTo(actual) <= 1e-9, "$expected, not $actual")

    private fun moved(on: Part = part, change: (Feature) -> Feature) = on.updating(block.creator, change)

    @Test
    fun aLocationCarriesTheVolumeKeepingItsFaces() {
        val evaluation = evaluate(moved { it.copy(location = listOf("5 mm", "-10 mm", "2.5 mm")) })
        val (low, high) = corners(evaluation)
        assertNear(Vec3(5.0, -10.0, 2.5), low)
        assertNear(Vec3(45.0, 20.0, 22.5), high)
        assertTrue(evaluation.solids.getValue(block).faces.any { it.name.value == "F1.top" }, "the top keeps its name")
    }

    @Test
    fun aQuarterTurnAboutZAboutItsOriginAtACornerSwingsTheBlockRound() {
        val corner = listOf("40 mm", "0 mm", "0 mm")
        val evaluation = evaluate(moved { it.copy(origin = corner, location = corner, rotation = listOf("0 deg", "0 deg", "90 deg")) })
        val (low, high) = corners(evaluation)
        assertNear(Vec3(10.0, -40.0, 0.0), low)
        assertNear(Vec3(40.0, 0.0, 20.0), high)
        assertEquals(40.0 * 30.0 * 20.0, MassProperties.of(evaluation.solids.getValue(block)).volume, 1e-6)
    }

    @Test
    fun aScaleGrowsAboutItsOrigin() {
        val evaluation = evaluate(
            moved { it.copy(origin = listOf("40 mm", "30 mm", "0 mm"), location = listOf("40 mm", "30 mm", "5 mm"), scale = "0.5") },
        )
        val (low, high) = corners(evaluation)
        assertNear(Vec3(20.0, 15.0, 5.0), low)
        assertNear(Vec3(40.0, 30.0, 15.0), high)
        assertEquals(20.0 * 15.0 * 10.0, MassProperties.of(evaluation.solids.getValue(block)).volume, 1e-6)
    }

    @Test
    fun aScaleOfNothingOrLessIsRefused() {
        val evaluation = Evaluator().evaluate(moved { it.copy(scale = "0") })
        assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
    }

    @Test
    fun itTurnsAboutItsOriginThenStandsItAtItsLocation() {
        val evaluation =
            evaluate(moved { it.copy(location = listOf("100 mm", "0 mm", "0 mm"), rotation = listOf("0 deg", "0 deg", "180 deg")) })
        val (low, high) = corners(evaluation)
        assertNear(Vec3(60.0, -30.0, 0.0), low)
        assertNear(Vec3(100.0, 0.0, 20.0), high)
    }

    @Test
    fun itsThreeAnglesTurnItAboutXThenYThenZ() {
        // About X a quarter: its depth stands up along z. Then about Z a quarter: its length lies along y.
        val evaluation = evaluate(moved { it.copy(rotation = listOf("90 deg", "0 deg", "90 deg")) })
        val (low, high) = corners(evaluation)
        assertEquals(20.0, high.x - low.x, 1e-9, "its height along x")
        assertEquals(40.0, high.y - low.y, 1e-9, "its length along y")
        assertEquals(30.0, high.z - low.z, 1e-9, "its depth along z")
    }

    @Test
    fun aCutterLeftWhereItIsCutsAMovedVolumeOnlyWhereTheyMeet() {
        // A volume stands where it is moved before what follows acts: a cutter placed by its own numbers stays where it
        // is, and cuts the volume only where they still meet (regression case 662).
        val (withHole, _) = moved { it.copy(location = listOf("0 mm", "0 mm", "50 mm")) }.adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("5 mm"),
                "20 mm",
                origin = listOf("20 mm", "15 mm", "0 mm"),
                operation = Operation.Cut(),
            ),
        )
        val evaluation = evaluate(withHole)
        val volume = MassProperties.of(evaluation.solids.getValue(block)).volume
        assertTrue(kotlin.math.abs(volume - 40.0 * 30.0 * 20.0) < 1e-6, "the hole stayed with its cutter, clear of the block: $volume")
        assertNear(Vec3(0.0, 0.0, 50.0), corners(evaluation).first)
    }

    @Test
    fun whereItStandsIsSavedAndReadBackAsItWasWritten() {
        val written = moved { it.copy(location = listOf("width / 2", "0 mm", "1 mm"), rotation = listOf("0 deg", "30 deg", "0 deg")) }
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single().features.single()
        assertEquals(written.features.single().location, read.location)
        assertEquals(written.features.single().rotation, read.rotation)
        assertEquals(written.features.single().origin, read.origin)
    }

    @Test
    fun aMoveElementOfAnOlderFileIsReadAsTheLocationOfWhatItMoved() {
        val text = """
            {"format":"dittocad","version":81,"parts":[{"id":"P1","name":"Part 1","nextFeature":3,"features":[
              {"id":"F1","name":"block","definition":{"kind":"extrude",
                "profile":{"kind":"rectangle","width":"40 mm","height":"30 mm"},"distance":"20 mm"}},
              {"id":"F2","name":"Move","definition":{"kind":"move","bodies":["F1"],"by":["5 mm","0 mm","0 mm"]}}
            ]}]}
        """.trimIndent()
        val read = DocumentFormat.decode(text).parts.single()
        assertEquals(listOf("F1"), read.features.map { it.id.value }, "no move element is left")
        assertNear(Vec3(5.0, 0.0, 0.0), corners(evaluate(read)).first)
    }

    @Test
    fun anOlderPlacementTurnedAboutAnEdgeIsReadAsItsLocationAndRotationStandingWhereItStood() {
        // The front bottom edge, along x at y = 0, z = 0: a quarter turn stood the block up in front of it.
        val text = """
            {"format":"dittocad","version":110,"parts":[{"id":"P1","name":"Part 1","nextFeature":2,"features":[
              {"id":"F1","name":"block","definition":{"kind":"extrude",
                "profile":{"kind":"rectangle","width":"40 mm","height":"30 mm"},"distance":"20 mm"},
               "placement":{"about":{"kind":"edge","edge":{"first":"F1.bottom","second":"F1.side0"}},"angle":"90 deg"}}
            ]}]}
        """.trimIndent()
        val read = DocumentFormat.decode(text).parts.single()
        val (low, high) = corners(evaluate(read))
        assertEquals(0.0, low.x, 1e-9)
        assertEquals(40.0, high.x, 1e-9)
        assertEquals(20.0, high.y - low.y, 1e-9, "its height now lies along y")
        assertEquals(30.0, high.z - low.z, 1e-9, "its depth now stands along z")
        val feature = read.features.single()
        assertTrue(feature.rotation.any { it.trim() != "0 deg" && it.trim() != "0" }, "turned: ${feature.rotation}")
    }

    @Test
    fun anOlderElementsOriginAndAnglesAreReadAsItsLocationAndRotation() {
        val text = """
            {"format":"dittocad","version":110,"parts":[{"id":"P1","name":"Part 1","nextFeature":2,"nextElement":3,
              "elements":[{"id":"E1","name":"holder","origin":["10 mm","0 mm","0 mm"]},
                {"id":"E2","name":"copy","origin":["0 mm","50 mm","0 mm"],"link":{"source":"E1","angles":["0 deg","0 deg","90 deg"]}}],
              "features":[{"id":"F1","name":"block","element":"E1","definition":{"kind":"extrude",
                "profile":{"kind":"rectangle","width":"40 mm","height":"30 mm"},"distance":"20 mm"}}]
            }]}
        """.trimIndent()
        val read = DocumentFormat.decode(text).parts.single()
        assertEquals(listOf("10 mm", "0 mm", "0 mm"), read.elementsById.getValue(dittocad.model.document.ElementId("E1")).location)
        val copy = read.elementsById.getValue(dittocad.model.document.ElementId("E2"))
        assertEquals(listOf("0 mm", "50 mm", "0 mm"), copy.location)
        assertEquals(listOf("0 deg", "0 deg", "90 deg"), copy.rotation)
    }
}
