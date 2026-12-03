package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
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
import dittocad.viewport.Ray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A part dragged has its drag solved for its own piece alone (PERF-60), and what depends on it still follows each step:
 * an element of another part held to it, and its pattern's copies.
 */
class DragFollowersTest {
    /** [session]'s part [part] dragged by its first face drawn, seen from above, by [by] across the view. */
    private fun dragged(session: Session, part: PartId, by: Vec3) {
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
        session.view.select(Selection.Part(part))
        val from = faceMiddle(face) + Vec3(0.0, 0.0, 100.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        session.dragPart(drag, Ray(from + by, -Vec3.Z))
        session.endGesture()
        assertTrue(!drag.blocked, "the step was taken")
    }

    @Test
    fun aPointOfAnotherPartHeldToTheDraggedPartsCornerFollowsIt() {
        val marker = Part(id = PartId("B"), name = "marker").adding("point", ConstructionFeature(Datum.Point())).first
        val plate = Part(id = PartId("A"), name = "plate")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val point = marker.features.single().id
        val link = SnapLink(
            SnappedHandle(marker.id, HandleOwner.Feature(point), HandleNames.LOCATION),
            checkNotNull(cornerAt(plate.id, BodyId("F1"), Vec3(40.0, 30.0, 20.0), Session(plate, "plate").evaluation.solids)),
        )
        val session = Session(
            Joining.placing(
                Document(parts = listOf(marker, plate)),
                mapOf(plate.id to Transform.translation(Vec3(0.0, 0.0, 5.0)), marker.id to Transform.translation(Vec3(100.0, 0.0, 0.0))),
            ).copy(snapLinks = listOf(link)),
            "parts",
        ).also { it.view.enterPart(null) }
        fun pointNow(): Vec3 = assertIs<DatumGeometry.Point>(session.resultOf(marker.id).evaluation.datums[point]).at
        // In the marker's own coordinates: the plate's corner at (40, 30, 20) stands 5 mm up, the marker 100 mm along X.
        assertTrue((pointNow() - Vec3(-60.0, 30.0, 25.0)).length <= WRITTEN, "at the corner: ${pointNow()}")
        dragged(session, plate.id, Vec3(0.0, 20.0, 0.0))
        assertEquals(Vec3(0.0, 20.0, 5.0), Joining.placementOf(session.document, plate.id).point(Vec3.ZERO), "the plate went")
        assertTrue((pointNow() - Vec3(-60.0, 50.0, 25.0)).length <= WRITTEN, "the point went with the corner: ${pointNow()}")
    }

    @Test
    fun aPatternsCopiesFollowTheirSourceDragged() {
        val p2 = PartId("P2")
        val session = Session(
            Document().updatingPart(PartId("P1")) {
                it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
            }.addingPart("Block").let { (document, block) ->
                document.updatingPart(block) {
                    it.adding(
                        "block",
                        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "20 mm")),
                    ).first
                }
            },
            "patterned",
        ).also { it.view.enterPart(null) }
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val copies = session.document.patterns.single().copies.map { it.part }
        val before = copies.map { Joining.placementOf(session.document, it).point(Vec3.ZERO) }
        dragged(session, p2, Vec3(0.0, 20.0, 0.0))
        assertEquals(Vec3(0.0, 20.0, 0.0), Joining.placementOf(session.document, p2).point(Vec3.ZERO), "the source went")
        val after = copies.map { Joining.placementOf(session.document, it).point(Vec3.ZERO) }
        assertEquals(before.map { it + Vec3(0.0, 20.0, 0.0) }, after, "its copies with it")
    }

    private companion object {
        const val WRITTEN = 1e-4
    }
}
