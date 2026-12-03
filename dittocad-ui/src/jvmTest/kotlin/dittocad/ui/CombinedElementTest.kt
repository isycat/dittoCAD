package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 636: Combine children is on by default, and the edges of the combined solid can be picked. A tray and a boss
 * standing in it, grouped: one solid, its faces and edges where the boss meets the floor there to pick.
 */
class CombinedElementTest {
    private fun part(): Part {
        val (tray, t) = Part().adding("tray", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"))
        return tray.adding("Shell", ShellFeature("2 mm", open = listOf(FaceReference("$t.top")))).first
            .adding(
                "boss",
                ExtrudeFeature(ProfileDefinition.Rectangle("6 mm", "6 mm"), "5 mm", origin = listOf("17 mm", "7 mm", "2 mm")),
            ).first
    }

    @Test
    fun groupedVolumesThatMeetAreOneSolidWithTheEdgesWhereTheyMeet() {
        val session = Session(Document.of(part()), "tray")
        val volume = session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }
        session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
        session.group()
        val element = session.part.elements.single()
        assertTrue(element.joined, "Combine children on")
        assertEquals(emptyList(), session.evaluation.problems)
        val solid = session.evaluation.solids.values.single()
        assertEquals(1, solid.shells.size)
        assertEquals(volume, MassProperties.of(solid).volume, 1e-6 * volume, "the same shape")
        val shown = session.scene.faces.map { it.body }.toSet()
        assertEquals(1, shown.size, "one solid shown and picked: $shown")
        // Where the boss stands on the floor, its sides meet the floor in edges of the one solid.
        val floorEdges = solid.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position).all { kotlin.math.abs(it.z - 2.0) < 1e-6 } &&
                listOf(edge.startVertex.position, edge.endVertex.position).all { it.x in 16.9..23.1 && it.y in 6.9..13.1 }
        }
        assertEquals(4, floorEdges.size, "the boss's foot, four edges on the floor")
    }

    /**
     * Distinct pieces are seen only in the composite element's own edit context. Inside the element, the tray and the
     * boss are pieces of their own to pick; out of it, in the part, the one solid again.
     */
    @Test
    fun piecesAreShownApartOnlyInsideTheElement() {
        val session = Session(Document.of(part()), "tray")
        session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
        session.group()
        val element = session.part.elements.single().id
        val solid = session.evaluation.solids.values.single()
        session.view.enter(element)
        assertEquals(2, session.scene.faces.map { it.body }.toSet().size, "the tray and the boss, each its own")
        assertTrue(session.part.elements.single().joined, "the document keeps Combine children on")
        session.view.enter(null)
        assertEquals(1, session.scene.faces.map { it.body }.toSet().size, "one solid in the part")
        assertEquals(solid.faces.size, session.evaluation.solids.values.single().faces.size)
    }
}
