package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.facePointAt
import dittocad.viewport.FaceKey
import dittocad.viewport.drawnAt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Links between parts (CON-08; Model: links): a point of one part held to the top of a pin a joint places reads the pin
 * where the joint puts it, as the pin follows the hole it is joined in.
 */
class JointPlacedLinksTest {
    private val plate = PartId("P1")
    private val pin = PartId("P2")

    private val session = Session(
        Document().updatingPart(plate) { part ->
            part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
                .adding(
                    "hole",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "-20 mm", origin = HOLE, operation = Operation.Cut()),
                ).first
                .adding("mark", ConstructionFeature(Datum.Point())).first
        }.addingPart("Pin").let { (document, _) ->
            document.updatingPart(pin) { part ->
                part.adding(
                    "pin",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm")),
                ).first
            }
        },
        "pinned",
    ).also { it.view.enterPart(null) }

    private fun round(part: PartId): FaceKey =
        session.view.shown.faces.single { it.face.surface is Cylinder && session.view.drawing.partOf(it.body) == part }

    private fun mark() = session.document.part(plate).features.single { it.name == "mark" }.id

    private fun markAt(): Vec3 = assertIs<DatumGeometry.Point>(session.resultOf(plate).evaluation.datums[mark()]).at

    /** The middle of the pin's top, in the plate's coordinates, where the joint places the pin. */
    private fun pinTop(): Vec3 {
        val placed = session.placing?.joined?.placements?.get(pin) ?: Joining.placementOf(session.document, pin)
        return Joining.placementOf(session.document, plate).inverse().point(placed.point(TOP))
    }

    @Test
    fun aPointHeldToAJoinedPinsTopFollowsThePinAsTheJointMovesIt() {
        session.view.select(round(plate))
        session.view.select(round(pin), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val pinBodies = session.resultOf(pin).evaluation.bodies
        val body = pinBodies.keys.single()
        val top = pinBodies.getValue(body).faces.single { it.surface is Plane && it.normalAt(TOP).z > 0.99 }
        val link = SnapLink(
            SnappedHandle(plate, HandleOwner.Feature(mark()), HandleNames.LOCATION),
            assertNotNull(facePointAt(pin, BodyId(body.value), top, TOP, pinBodies)),
        )
        session.changeDocument(session.document.copy(snapLinks = session.document.snapLinks + link))
        assertTrue((markAt() - pinTop()).length <= WRITTEN, "on the pin's top: ${markAt()} against ${pinTop()}")
        session.changeDocument(
            session.document.updatingPart(plate) { part ->
                part.updating(part.features.single { it.name == "hole" }.id) {
                    it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf("10 mm", "20 mm", "15 mm")))
                }
            },
        )
        // The pin's face stands where its volume does; it is drawn through its placement.
        val round = round(pin)
        val origin = session.view.shown.drawnAt(round.body, (round.face.surface as Cylinder).frame.origin)
        assertTrue(((origin - Vec3(10.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "the pin follows the hole: $origin")
        assertTrue((markAt() - pinTop()).length <= WRITTEN, "and the point the pin: ${markAt()} against ${pinTop()}")
    }

    private companion object {
        val TOP = Vec3(100.0, 50.0, 30.0)
        val HOLE = listOf("20 mm", "20 mm", "15 mm")

        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
