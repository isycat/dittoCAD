package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 580: a double click on an assembly, or Edit on it, opens its edit context, as a part's does: looked at
 * whole, only its own parts are picked, a part added goes into it, and Escape leaves a part opened from it back to it,
 * then out of it.
 */
class AssemblyContextTest {
    private val session = Session(Part(), "doc").apply {
        add("outside", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        view.enterPart(null)
        addAssembly()
    }
    private val outside = session.document.parts.first().id
    private val assembly = (session.view.selection as Selection.Assembly).id
    private val inside = session.run {
        addPart()
        add("inside", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("40 mm", "0 mm", "0 mm")))
        view.enterPart(null)
        active
    }

    @Test
    fun anAssemblyOpensItsContextWhereOnlyItsPartsArePicked() {
        assertEquals(assembly, session.document.parts.single { it.id == inside }.assembly, "added in the assembly picked")
        assertNull(session.view.assembly)
        assertNotNull(opening(session, Selection.Assembly(assembly)), "an assembly opens as a part does").invoke()
        assertEquals(assembly, session.view.assembly)
        assertFalse(session.view.inPart, "looked at whole")
        assertEquals(Selection.Assembly(assembly), session.view.selection, "what is opened is what is selected")
        assertNull(opening(session, Selection.Assembly(assembly)), "open already")
        val reach = session.view.reacher()
        val faces = session.view.drawing.scene.faces.groupBy { session.view.drawing.partOf(it.body) }
        assertTrue(faces.getValue(inside).all(reach), "its own parts are picked")
        assertTrue(faces.getValue(outside).none(reach), "the others are not")
    }

    @Test
    fun escapeLeavesAPartOpenedFromItBackToItThenOutOfIt() {
        val workspace = Workspace(session)
        session.view.enterAssembly(assembly)
        session.addPart()
        assertEquals(assembly, session.document.part(session.active).assembly, "a part added goes into the assembly open")
        assertTrue(session.view.inPart)
        workspace.runKeys("Escape")
        assertFalse(session.view.inPart)
        assertEquals(assembly, session.view.assembly, "back to the assembly the part was opened from")
        workspace.runKeys("Escape")
        assertNull(session.view.assembly, "out of it, to the document's own level")
        session.view.enterAssembly(assembly)
        session.view.enterPart(outside)
        assertNull(session.view.assembly, "a part from outside it leaves it")
    }
}
