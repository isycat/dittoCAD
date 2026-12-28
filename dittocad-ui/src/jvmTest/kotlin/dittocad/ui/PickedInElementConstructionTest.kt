package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A construction point or plane made from picks on a block inside a moved, turned element, while editing in it, lies
 * where it was picked: its numbers are written in the element's coordinates, as every place is kept.
 */
class PickedInElementConstructionTest {
    private fun session(): Session {
        val (held, element) = Part().addingElement("held")
        val placed = held.copy(
            elements = held.elements.map {
                it.copy(location = listOf("10 mm", "-5 mm", "3 mm"), rotation = listOf("0 deg", "20 deg", "90 deg"))
            },
        )
        val (part, _) = placed.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "6 mm"), element = element)
        return Session(part, "held").also { it.view.enter(element) }
    }

    private fun Session.corners(): List<Vec3> =
        evaluation.solids.values.single().faces.flatMap { face -> face.edges.map { it.startVertex.position } }.distinct()

    @Test
    fun aPointPickedOnACornerLiesOnThatCorner() {
        val session = session()
        val corner = session.corners().first()
        val point = assertNotNull(session.addConstruction("point", ConstructionPicks.pointAt(corner)))
        val at = (session.evaluation.datums.getValue(point) as DatumGeometry.Point).at
        assertTrue(at.distanceTo(corner) <= 1e-3, "on the corner $corner, got $at")
    }

    @Test
    fun aPlaneThroughThreePickedCornersHoldsThem() {
        val session = session()
        val (a, b, c) = session.corners()
        val datum = checkNotNull(ConstructionPicks.planeThrough(listOf(a, b, c)))
        val plane = assertNotNull(session.addConstruction("plane", datum))
        val frame = (session.evaluation.datums.getValue(plane) as DatumGeometry.Plane).frame
        listOf(a, b, c).forEach { corner ->
            assertTrue(frame.origin.distanceTo(a) <= 1e-3 && kotlin.math.abs((corner - frame.origin) dot frame.z) <= 1e-3, "holds $corner")
        }
    }
}
