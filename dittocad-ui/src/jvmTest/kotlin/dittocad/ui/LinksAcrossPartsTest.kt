package dittocad.ui

import dittocad.kernel.math.Transform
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
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.cornerAt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Construction of one part held to a corner of another part (CON-08; Model: links): the window makes the other part
 * first, so the link is solved as the part is made, where the two parts stand, and follows the other part's edits.
 */
class LinksAcrossPartsTest {
    // The marker comes first in the document: it is made after the plate all the same.
    private val marker = Part(id = PartId("B"), name = "marker").adding("point", ConstructionFeature(Datum.Point())).first
    private val plate = Part(id = PartId("A"), name = "plate").withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "thickness")).first
    private val point = marker.features.single().id
    private val link = SnapLink(
        SnappedHandle(marker.id, HandleOwner.Feature(point), HandleNames.LOCATION),
        checkNotNull(cornerAt(plate.id, BodyId("F1"), Vec3(40.0, 30.0, 20.0), Session(plate, "plate").evaluation.bodies)),
    )
    private val session = Session(
        Joining.placing(
            Document(parts = listOf(marker, plate)),
            mapOf(plate.id to Transform.translation(Vec3(0.0, 0.0, 5.0)), marker.id to Transform.translation(Vec3(100.0, 0.0, 0.0))),
        ).copy(snapLinks = listOf(link)),
        "parts",
    )

    private fun pointNow(): Vec3 = assertIs<DatumGeometry.Point>(session.resultOf(marker.id).evaluation.datums[point]).at

    @Test
    fun aPointHeldToAnotherPartsCornerFollowsItsEdits() {
        // In the marker's own coordinates: the plate's corner at (40, 30, 20) stands 5 mm up, the marker 100 mm along X.
        assertTrue((pointNow() - Vec3(-60.0, 30.0, 25.0)).length <= WRITTEN, "at the corner: ${pointNow()}")
        assertTrue(link in session.resultOf(marker.id).evaluation.links.held, "solved as the marker is made")
        session.changeDocument(session.document.updatingPart(plate.id) { it.withParameter("thickness", "26 mm") })
        assertTrue((pointNow() - Vec3(-60.0, 30.0, 31.0)).length <= WRITTEN, "up with the thicker plate: ${pointNow()}")
        assertTrue(session.document.snapLinks == listOf(link), "the link kept as it was written")
    }

    @Test
    fun partsWhoseLinksReadEachOtherAreBothSolved() {
        // The marker's second point stands on its own; the plate's own point is held to it, as the marker's first point is
        // held to the plate's corner: each part reads the other.
        val (withFree, free) = marker.adding("free", ConstructionFeature(Datum.Point(listOf("10 mm", "0 mm", "0 mm"))))
        val (withPin, pin) = plate.adding("pin", ConstructionFeature(Datum.Point()))
        val back = SnapLink(
            SnappedHandle(plate.id, HandleOwner.Feature(pin), HandleNames.LOCATION),
            Anchor.Construction(marker.id, free),
        )
        val both = Session(
            Joining.placing(
                Document(parts = listOf(withFree, withPin)),
                mapOf(plate.id to Transform.translation(Vec3(0.0, 0.0, 5.0)), marker.id to Transform.translation(Vec3(100.0, 0.0, 0.0))),
            ).copy(snapLinks = listOf(link, back)),
            "parts",
        )
        val held = assertIs<DatumGeometry.Point>(both.resultOf(marker.id).evaluation.datums[point]).at
        assertTrue((held - Vec3(-60.0, 30.0, 25.0)).length <= WRITTEN, "the marker's point at the plate's corner: $held")
        val pinned = assertIs<DatumGeometry.Point>(both.resultOf(plate.id).evaluation.datums[pin]).at
        // The marker's free point, 10 mm along its X, stands at 110 mm; in the plate's coordinates 5 mm down.
        assertTrue((pinned - Vec3(110.0, 0.0, -5.0)).length <= WRITTEN, "the plate's point at the marker's free point: $pinned")
    }

    private companion object {
        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
