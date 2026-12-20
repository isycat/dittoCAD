package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Delete on one face a fillet or chamfer made takes that edge out of it, the rest kept; the last taken, the blend goes
 * as a deleted feature does. Each one undo step (regression case 364).
 */
class BlendFaceDeleteTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)
    private val sides = listOf("F1.side0", "F1.side2")

    private fun blended(shape: BlendShape) {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val edges = sides.map { side ->
            val edge = Blends.edgesBetween(body, FaceName("F1.top"), FaceName(side)).single()
            EdgeKey("F1", edge, setOf(FaceName("F1.top"), FaceName(side)))
        }
        session.view.select(Selection.Edges(edges))
        assertTrue(workspace.runCommand(if (shape == BlendShape.FILLET) Commands.FILLET else Commands.CHAMFER))
        assertEquals(emptyList(), session.evaluation.problems)
    }

    private fun blend() = session.part.features.last().definition as? BlendFeature

    private fun deleteFaceAlong(side: String) {
        val face = session.evaluation.solids.getValue(BodyId("F1")).faces.single {
            it.name.value.startsWith("F2[") && side in it.name.value
        }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", face))))
        assertTrue(workspace.runCommand(Commands.DELETE))
    }

    @Test
    fun aFilletsFaceDeletedTakesItsEdgeOutAndTheLastTakesTheFillet() {
        blended(BlendShape.FILLET)
        deleteFaceAlong("side0")
        assertEquals(listOf(EdgeReference(FaceReference("F1.side2"), FaceReference("F1.top"))), blend()?.edges, "the other edge kept")
        assertEquals(emptyList(), session.evaluation.problems)
        deleteFaceAlong("side2")
        assertEquals(listOf("F1"), session.part.features.map { it.id.value }, "the last edge taken, the fillet goes")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(1, blend()?.edges?.size, "one undo, one edge back")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(2, blend()?.edges?.size)
    }

    @Test
    fun aChamfersFaceIsTakenOutTheSameWay() {
        blended(BlendShape.CHAMFER)
        deleteFaceAlong("side2")
        assertEquals(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), blend()?.edges)
    }

    @Test
    fun aFaceNamedAfterTwoFacesStandsForTheEdgeBetweenThem() {
        val edge = { a: String, b: String -> FeatureReference.Edge(EdgeReference(FaceReference(a), FaceReference(b))) }
        assertEquals(
            listOf(FeatureReference.Face(FaceReference("F2[F1.side0|F1.top]#1")), edge("F1.side0", "F1.top"), edge("F1.top", "F1.side0")),
            referencesOf(FaceName("F2[F1.side0|F1.top]#1")),
        )
        assertEquals(listOf(FeatureReference.Face(FaceReference("F1.top"))), referencesOf(FaceName("F1.top")))
    }
}
