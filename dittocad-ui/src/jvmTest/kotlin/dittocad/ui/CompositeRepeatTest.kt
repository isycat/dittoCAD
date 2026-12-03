package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A composite whose pieces Combine children joined is one solid: picked as its row, it is patterned and mirrored
 * whole, after the composite, as any one volume is.
 */
class CompositeRepeatTest {
    private fun tray(): Session {
        val (start, tray) = Part().addingElement("tray")
        val part = start
            .adding("floor", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "2 mm"), element = tray).first
            .adding(
                "wall",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "2 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "2 mm")),
                element = tray,
            ).first
        return Session(part, "tray").also { it.view.select(Selection.Element(tray)) }
    }

    @Test
    fun theCompositePickedIsPatternedAndMirroredWhole() {
        listOf(Commands.PATTERN, Commands.MIRROR).forEach { command ->
            val session = tray()
            val faces = session.evaluation.solids.values.single().faces.size
            assertTrue(Workspace(session).runCommand(command), "$command offered on the composite")
            val made = session.part.features.last()
            assertNull(made.element, "$command: after the composite")
            assertEquals(emptyList(), session.evaluation.problems.map { it.said }, "$command")
            assertTrue(session.evaluation.solids.size >= 2, "$command: the solid and its copies")
            session.evaluation.solids.values.forEach { assertEquals(faces, it.faces.size, "$command: the whole L each time") }
        }
    }
}
