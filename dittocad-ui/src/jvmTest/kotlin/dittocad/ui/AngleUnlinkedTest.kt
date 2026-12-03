package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.EdgeKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * CON-04 (Model: links): a plane at an angle about an edge, its facing unlinked from the face it was measured from, keeps
 * passing through the edge as the edge moves: only that part is broken.
 */
class AngleUnlinkedTest {
    private val withBox = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val session = Session(withBox.first, "box")
    private val box = withBox.second

    private fun uprightAt(x: Double, y: Double) = session.evaluation.solids.values.single().edges.first { edge ->
        edge.curve is Line &&
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.x - x) < 1e-9 && abs(it.position.y - y) < 1e-9 }
    }

    private fun assertThrough(plane: DatumGeometry.Plane, vararg points: Vec3) = points.forEach { point ->
        val off = (point - plane.frame.origin) dot plane.frame.z.normalized()
        assertTrue(abs(off) <= WRITTEN, "through $point: ${plane.frame}")
    }

    @Test
    fun aPlaneAtAnAngleAboutAnEdgeKeepsPassingThroughItOnceItsFaceIsUnlinked() {
        val edge = uprightAt(40.0, 30.0)
        val faces = session.evaluation.solids.values.single().faces.filter { edge in it.edges }.map { it.name }.toSet()
        session.view.select(Selection.Edges(listOf(EdgeKey(box.value, edge, faces))))
        assertTrue(
            Workspace(session).runWay(
                HoldTools.ALL.flatMap {
                    it.ways
                }.first { it.id == HoldTools.PLANE_AT_ANGLE },
            ) != null,
            "the way runs",
        )
        val plane = session.part.features.last().id
        val facing = session.document.snapLinks.single {
            it.handle.of == HandleOwner.Feature(plane) && it.handle.names == listOf(HandleNames.FACING)
        }
        session.unlinkSnap(facing)
        assertTrue(session.document.snapLinks.any { it.handle.of == HandleOwner.Feature(plane) }, "the rest still hold")
        session.change(session.part.updating(box) { it.copy(location = listOf("15 mm", "5 mm", "0 mm")) })
        val moved = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane])
        assertThrough(moved, Vec3(55.0, 35.0, 0.0), Vec3(55.0, 35.0, 20.0))
    }

    private companion object {
        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
