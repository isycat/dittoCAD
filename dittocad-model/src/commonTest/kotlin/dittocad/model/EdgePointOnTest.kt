package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.edgePointOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * An edge picked is named as that edge, even from its corner, where every edge meeting there is as near: found again by
 * the corner's point, a line picked upright at a block's corner was tied to the edge along its foot (CON-03).
 */
class EdgePointOnTest {
    @Test
    fun anEdgeIsNamedByItsOwnFacesFromItsCorner() {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
        val bodies = Evaluator().evaluate(part).bodies
        val block = bodies.getValue(BodyId("F1"))
        val corner = Vec3(60.0, 0.0, 0.0)
        for (edge in block.edges.filter { corner == it.startVertex.position || corner == it.endVertex.position }) {
            val anchor = assertNotNull(edgePointOn(part.id, BodyId("F1"), edge, corner, bodies))
            val faces = block.faces.filter { face -> edge in face.edges }.map { it.name.value }.toSet()
            assertEquals(faces, anchor.faces.map { it.made }.toSet(), "named by the faces of the edge from $corner to its other end")
        }
    }
}
