package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.alone
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FaceWay
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.dependencies
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A flat face turned about an edge it shares with another face, as a feature in the part's order. */
class FaceTurnTest {
    private val plate = BodyId("F1")

    // A 40 x 30 x 20 block from the origin; its front, side0, runs along x at y = 0.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun turned(angle: String) =
        block.adding("turn", FaceRotation(FaceReference("F1.top"), edgeWith("F1.side0"), angle).alone()).first

    private fun edgeWith(face: String) = RotationAxis.Edge(EdgeReference(FaceReference("F1.top"), FaceReference(face)))

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation) = MassProperties.of(evaluation.bodies.getValue(plate)).volume

    @Test
    fun theTopTurnedAboutItsFrontEdgeLeansByTheAngle() {
        val evaluation = evaluate(turned("10 deg"))
        val wedge = 40.0 * 30.0 * 30.0 * tan(10 * PI / 180) / 2
        val turnedVolume = volume(evaluation)
        assertTrue(abs(abs(turnedVolume - 40.0 * 30.0 * 20.0) - wedge) <= 1e-6, "a wedge of $wedge on or off the block: $turnedVolume")
        val top = evaluation.bodies.getValue(plate).faces.single { it.name.value == "F1.top" }
        assertEquals(kotlin.math.cos(10 * PI / 180), abs((top.surface as Plane).frame.z.z), 1e-12)
        val other = volume(evaluate(turned("-10 deg")))
        assertEquals(2 * 40.0 * 30.0 * 20.0, turnedVolume + other, 1e-6, "the other way, the same wedge the other side")
    }

    /** Where the turn took the top, as its row says: by what it made, never by how its numbers are written. */
    private fun wayOf(evaluation: Evaluation): FaceWay? = (evaluation.outcomes.values.last() as? FeatureOutcome.Done)?.way

    @Test
    fun aTurnInwardIsACutOutwardAnExtensionAcrossItsPlaneBoth() {
        val whole = 40.0 * 30.0 * 20.0
        listOf("10 deg", "-10 deg").forEach { angle ->
            val evaluation = evaluate(turned(angle))
            val expected = if (volume(evaluation) < whole) FaceWay.IN else FaceWay.OUT
            assertEquals(expected, wayOf(evaluation), "$angle: ${volume(evaluation)}")
        }
        assertEquals(setOf(FaceWay.IN, FaceWay.OUT), listOf("10 deg", "-10 deg").map { wayOf(evaluate(turned(it))) }.toSet())
        val across = RotationAxis.Principal(Axis.X, listOf("0 mm", "15 mm", "20 mm"))
        val crossing = evaluate(block.adding("turn", FaceRotation(FaceReference("F1.top"), across, "10 deg").alone()).first)
        assertEquals(FaceWay.BOTH, wayOf(crossing))
        assertEquals("cut and extension", FaceWay.BOTH.word)
    }

    @Test
    fun aTurnIsSavedAndReadBackAsItWasWritten() {
        val part = turned("tilt")
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part.features.last().definition, read.features.last().definition)
    }

    @Test
    fun aFaceTurnedAboutOneItDoesNotMeetSaysSo() {
        val evaluation = Evaluator().evaluate(
            block.adding("turn", FaceRotation(FaceReference("F1.top"), edgeWith("F1.bottom"), "10 deg").alone()).first,
        )
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("meet along no straight edge" in failed.problem.said.toString(), failed.problem.said.toString())
    }

    @Test
    fun theTopTurnedAboutALineAcrossItsMiddleKeepsTheVolume() {
        val across = RotationAxis.Principal(Axis.X, listOf("0 mm", "15 mm", "20 mm"))
        val evaluation = evaluate(block.adding("turn", FaceRotation(FaceReference("F1.top"), across, "10 deg").alone()).first)
        assertEquals(40.0 * 30.0 * 20.0, volume(evaluation), 1e-6, "as much rises at the back as falls at the front")
    }

    @Test
    fun theTopTurnedAboutAConstructionLineAlongItsFrontEdgeIsTheEdgesTurn() {
        val (withLine, line) = block.adding("front", ConstructionFeature(Datum.Line(Axis.X, listOf("0 mm", "0 mm", "20 mm"))))
        val about = withLine.adding("turn", FaceRotation(FaceReference("F1.top"), RotationAxis.Construction(line), "10 deg").alone()).first
        val edge = volume(evaluate(turned("10 deg")))
        val other = volume(evaluate(turned("-10 deg")))
        assertTrue(
            abs(volume(evaluate(about)) - edge) <= 1e-6 || abs(volume(evaluate(about)) - other) <= 1e-6,
            "one of the edge's two ways",
        )
        assertEquals(setOf(line, FeatureId("F1")), about.features.last().dependencies(), "after its line")
    }

    @Test
    fun aTurnSavedAboutAFaceReadsAsAboutTheEdgeTheyShare() {
        val saved = asTurnElements(DocumentFormat.encode(Document.of(turned("10 deg")))).replace(
            Regex("""("about": )\{[^}]*"second": ("[^"]*")\s*}\s*}"""),
            "$1$2",
        ).replace("\"version\": ${Document.VERSION}", "\"version\": 54")
        assertTrue("\"about\": \"F1.side0\"" in saved, saved)
        val rotation = (turned("10 deg").features.last().definition as FaceMoveFeature).rotations.single()
        assertEquals(
            listOf(rotation),
            DocumentFormat.decode(saved).parts.single().features.single().faceRotations,
            "a rotation of the block's top",
        )
    }
}
