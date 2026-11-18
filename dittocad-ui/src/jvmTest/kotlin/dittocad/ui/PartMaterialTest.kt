package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import dittocad.viewport.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Owner report 574. A part picked whole offers Material, which opens in its
 * inspector; what is chosen is every volume's, drawn so in the document looked at whole, one step to undo, and an
 * instance of the part is made in it too.
 */
class PartMaterialTest {
    private val p2 = PartId("P2")
    private val red = Material(Colour(200, 30, 30))

    // Two parts of two cubes each, the second standing apart.
    private fun session(): Session {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val document = Document().updatingPart(PartId("P1")) { it.adding("cube", cube).first }.addingPart("Wheel").let { (two, wheel) ->
            two.updatingPart(wheel) { part ->
                part.adding("hub", cube).first.adding("rim", cube.copy(origin = listOf("20 mm", "0 mm", "0 mm"))).first
            }
        }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(40.0, 0.0, 0.0)))) }
        return Session(document, "material").also { it.view.enterPart(null) }
    }

    private fun Session.colourOf(part: PartId): Set<Rgb> =
        view.shown.bodies.filter { view.drawing.partOf(it.id) == part }.map { it.color }.toSet()

    @Test
    fun aPartPickedWholeOffersItsMaterialWhichEveryVolumeOfItTakes() {
        val workspace = Workspace(session())
        val session = checkNotNull(workspace.front)
        session.view.select(Selection.Part(p2))
        val command = workspace.commands.single { it.id == PART_MATERIAL }
        assertTrue(command.available(workspace), "offered for a part picked whole")
        command.run(workspace)
        assertTrue(session.view.materialAsked, "its material asked to open in the inspector")
        assertNull(session.partMaterial(p2), "none set yet: the part's colour")
        session.setPartMaterial(p2, red)
        assertEquals(red, session.partMaterial(p2))
        assertTrue(session.document.part(p2).features.all { it.material == red }, "every volume's")
        assertEquals("Set material of Wheel", session.undoSteps.first())
        assertEquals(setOf(Rgb(200, 30, 30)), session.colourOf(p2), "drawn so with the document looked at whole")
        session.undo()
        assertNull(session.partMaterial(p2))
        session.view.select(Selection.Feature(session.document.part(PartId("P1")).features.first().id))
        assertTrue(!command.available(workspace), "not offered for anything but a part picked whole")
    }

    @Test
    fun anInstanceIsMadeInItsSourcesMaterial() {
        val session = session()
        session.instancePart(p2)
        val instance = session.document.parts.single { it.link?.source == p2 }.id
        session.setPartMaterial(instance, red)
        assertEquals(red, session.partMaterial(p2), "set on its source, which it is made as")
        assertEquals(red, session.partMaterial(instance))
        assertEquals(setOf(Rgb(200, 30, 30)), session.colourOf(instance))
    }
}
