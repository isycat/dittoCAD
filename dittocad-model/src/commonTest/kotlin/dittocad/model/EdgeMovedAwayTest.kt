package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.locatingFace
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.edgeMovedAway
import dittocad.model.evaluation.movedEdgeOf
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A fillet that fails for want of its edge, where a move of one of its faces took the edge away, says which face's move did. */
class EdgeMovedAwayTest {
    private val fit = Tolerance.DEFAULT
    private val low = 4.0
    private val step = 0.4
    private val wallAt = 6.0
    private val length = 10.0

    /** A block with a step: a low land from the wall to the end, a high land before the wall. */
    private fun stepped(): Part {
        val outline = listOf(
            Vec2(0.0, 0.0),
            Vec2(length, 0.0),
            Vec2(length, low),
            Vec2(wallAt, low),
            Vec2(wallAt, low + step),
            Vec2(0.0, low + step),
        )
        val stock = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), length, "stepped", fit).orThrow()
        val file = StepExport.write("stepped", listOf(StepSolid("stepped", stock)), "")
        return StepDocuments.read(file, "stepped.step", asDocument = false).document.parts.single()
    }

    private fun bodyOf(part: Part): Body = Evaluator().evaluate(part).bodies.values.single().laidOut()

    private fun flatAt(body: Body, normal: Vec3, at: Double): Face = body.faces.single { face ->
        val on = face.edges.first().midpoint
        face.surface is Plane && face.normalAt(on).distanceTo(normal) <= fit.linear && abs(on.dot(normal) - at) <= fit.linear
    }

    private fun referenceOf(face: Face) = FaceReference(face.name.value)

    private fun filleted(part: Part, a: Face, b: Face) =
        part.adding("round", BlendFeature(listOf(EdgeReference(referenceOf(a), referenceOf(b))), "0.1 mm"))

    private fun moved(part: Part, face: Face, by: Vec3) =
        part.locatingFace(FaceLocation(referenceOf(face), listOf(by.x, by.y, by.z).map { "$it mm" }), null)

    /** A land raised level with the next closes the wall between them up: the wall's fillet makes nothing, and says nothing. */
    @Test
    fun aFilletOfAWallAMoveClosedUpMakesNothingAndIsBackWhenTheMoveIs() {
        val part = stepped()
        val body = bodyOf(part)
        val land = flatAt(body, Vec3.Z, low)
        val wall = flatAt(body, Vec3.X, wallAt)
        val (round, fillet) = filleted(part, land, wall)
        assertEquals(1, assertIs<FeatureOutcome.Done>(Evaluator().evaluate(round).outcomes[fillet]).modified.size)
        val raised = Evaluator().evaluate(moved(round, land, Vec3.Z * step))
        assertEquals(0, assertIs<FeatureOutcome.Done>(raised.outcomes[fillet]).modified.size)
        assertEquals(0, raised.problems.size)
    }

    @Test
    fun theEdgeAMoveTookIsTheFirstOnAMovedFace() {
        val (a, b, c) = listOf("A", "B", "C").map(::FaceReference)
        val blend = BlendFeature(listOf(EdgeReference(a, b), EdgeReference(b, c)), "0.1 mm")
        assertEquals(c to b, movedEdgeOf(blend, setOf(c)))
        assertEquals(b to a, movedEdgeOf(blend, setOf(b, c)))
        assertEquals(null, movedEdgeOf(blend, emptySet()))
    }

    @Test
    fun aFilletWhoseEdgeNoMoveTookFailsAsBefore() {
        val part = stepped()
        val body = bodyOf(part)
        val land = flatAt(body, Vec3.Z, low)
        val wall = flatAt(body, Vec3.X, wallAt)
        val gone = BlendFeature(listOf(EdgeReference(referenceOf(land), FaceReference("no such face"))), "0.1 mm")
        val (round, fillet) = part.adding("round", gone)
        val failed = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(round).outcomes[fillet])
        assertEquals("none of the edges it fillets is there", failed.problem.message, "beside ${wall.name}")
    }

    @Test
    fun eachWayAMoveTakesAnEdgeAwayHasItsSentence() {
        val (a, b) = FaceReference("A") to FaceReference("B")
        assertEquals(
            "moved as it is, A no longer meets B, so the edge between them is gone",
            edgeMovedAway(a, b, faceThere = true, otherThere = true).message,
        )
        assertEquals(
            "moved as it is, A has closed up the face beside it, so the edge between them is gone",
            edgeMovedAway(a, b, faceThere = true, otherThere = false).message,
        )
        assertEquals(
            "a face its edge lay on was moved until it closed up, so the edge is gone",
            edgeMovedAway(a, b, faceThere = false, otherThere = true).message,
        )
    }
}
