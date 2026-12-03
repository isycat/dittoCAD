package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.facePointAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A plane at an angle about a volume's edge (CON-08; Model: links): facing the edge's face turned about the edge, located
 * on the edge and its x axis aimed along it. The model holds all three as the volume changes: aimed already as near as
 * its written numbers allow, it is not turned again, so solving it once more leaves it where it is.
 */
class AimingSettlesTest {
    private val plate = Part().withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
    private val bodies = Evaluator().evaluate(plate).solids
    private val body = BodyId("F1")
    private val far = checkNotNull(cornerAt(plate.id, body, Vec3(0.0, 40.0, 20.0), bodies))
    private val near = checkNotNull(cornerAt(plate.id, body, Vec3(0.0, 0.0, 20.0), bodies))
    private val top = checkNotNull(
        facePointAt(plate.id, body, bodies.getValue(body).faces.first { it.name.value == "F1.top" }, Vec3(0.0, 20.0, 20.0), bodies),
    )
    private val made = plate.adding("tilted", ConstructionFeature(Datum.Plane()))
    private val tilted = made.second
    private val part = made.first.updating(tilted) {
        it.copy(location = listOf("0 mm", "20 mm", "20 mm"), rotation = listOf("45 deg", "0 deg", "-90 deg"))
    }

    private fun tied(part: Part): Document {
        val edge = Anchor.Between(part.id, listOf(far, near))
        fun held(names: List<String>, to: Anchor, offset: String = "") =
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(tilted), names), to, offset)
        return Document.of(part).copy(
            snapLinks = listOf(
                held(listOf(HandleNames.FACING), Anchor.Turned(part.id, top, edge), "45 deg"),
                held(listOf(HandleNames.AIMING), near),
                held(HandleNames.LOCATION, edge),
            ),
        )
    }

    @Test
    fun aPlaneAimedAlongAVolumesEdgeFollowsTheEdgeAsTheVolumeThickens() {
        val evaluation = Evaluator().evaluate(tied(part.withParameter("thickness", "25 mm")), part.id)
        assertEquals(3, evaluation.links.held.size, "all three parts hold")
        val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[tilted]).frame
        assertEquals(25.0, frame.origin.z, WRITTEN, "on the edge where it went")
        assertEquals(1.0, -frame.x.normalized().y, NEAR, "its x axis along the edge")
    }

    private companion object {
        const val NEAR = 1e-6

        // Locations a link solves are written to the micrometre.
        const val WRITTEN = 1e-4
    }
}
