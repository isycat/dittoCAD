package dittocad.model

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * CON-03: a plane tangent to a hole's cylinder, located where it touches it, facing out from its axis and its x aimed
 * along the axis, follows the hole as the hole moves.
 */
class TangentPlaneFollowsTest {
    private fun hole(x: String, y: String = "20 mm") = ExtrudeFeature(
        ProfileDefinition.Circle("8 mm"),
        "-40 mm",
        origin = listOf(x, y, "30 mm"),
        operation = Operation.Cut(),
    )

    private val withHole = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm")).first
        .adding("hole", hole("40 mm")).first
    private val holeId = withHole.features.last().id
    private val bodies = Evaluator().evaluate(withHole).solids
    private val side = bodies.getValue(BodyId("F1")).faces.first { it.surface is Cylinder }
    private val touches = Vec3(32.108848609, 18.684808102, 40.0)
    private val at = checkNotNull(facePointAt(withHole.id, BodyId("F1"), side, touches, bodies))
    private val made = withHole.adding("tangent", ConstructionFeature(Datum.Plane()))
    private val plane = made.second

    private fun tied(part: Part, aimed: Boolean): Document {
        fun held(names: List<String>, to: Anchor) = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), names), to)
        return Document.of(part).copy(
            snapLinks = listOfNotNull(
                held(listOf(HandleNames.FACING), Anchor.Between(part.id, listOf(at.copy(at = listOf(at.at[0] + PI, at.at[1])), at))),
                held(listOf(HandleNames.AIMING), checkNotNull(facePointAt(part.id, BodyId("F1"), side, touches + Vec3.Z, bodies)))
                    .takeIf { aimed },
                held(HandleNames.LOCATION, at),
            ),
        )
    }

    /** Where the plane ends up once the hole is moved to [moved], every link part holding it, solved as it was made. */
    private fun placed(aimed: Boolean, moved: ExtrudeFeature = hole("30 mm")): Vec3 {
        val start = made.first.updating(plane) {
            it.copy(
                location = listOf("32.108848609 mm", "18.684808102 mm", "40 mm"),
                rotation = listOf("9.462322208 deg", "-90 deg", "0 deg"),
            )
        }
        val document = tied(start.updating(holeId) { it.copy(definition = moved) }, aimed)
        val evaluation = Evaluator().evaluate(document, start.id)
        assertEquals(document.snapLinks.toSet(), evaluation.links.held, "every link part held, none left to the window")
        val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[plane]).frame
        // Its x stays along the upright axis: nothing chased tilts it.
        assertTrue((frame.x.normalized() - Vec3.Z).length <= TURNED, "its x along the axis: ${frame.x}")
        return frame.origin
    }

    @Test
    fun facingAndLocatedItFollowsTheHole() {
        assertOn(Vec3(22.108848609, 18.684808102, 40.0), placed(aimed = false))
    }

    @Test
    fun aimedAlongTheAxisTooItStillFollowsTheHole() {
        assertOn(Vec3(22.108848609, 18.684808102, 40.0), placed(aimed = true))
    }

    /**
     * Moved across its tangent, a turned plane is located on the place itself, not a rounding of it along its own turned
     * axes, so its aim, a millimetre up the axis, is met and stays met when solved again.
     */
    @Test
    fun aimedAndMovedAcrossItFollowsTheHole() {
        assertOn(Vec3(32.108848609, 23.684808102, 40.0), placed(aimed = true, moved = hole("40 mm", "25 mm")))
    }

    /** [at] on [place] itself, as near as a location's nine places written allow. */
    private fun assertOn(place: Vec3, at: Vec3) = assertTrue((place - at).length <= ON, "on $place, not $at")

    private companion object {
        const val ON = 1e-8

        // An angle written to a ten-thousandth of a degree turns a way by under 2e-6.
        const val TURNED = 1e-5
    }
}
