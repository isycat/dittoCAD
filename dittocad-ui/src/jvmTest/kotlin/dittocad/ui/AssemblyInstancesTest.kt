package dittocad.ui

import dittocad.model.document.PartLink
import dittocad.model.evaluation.InstancesFollowed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The same instancing as an element's, linked, with Unlink. Copy as instance and Unlink act on a part and on an
 * assembly as on an element.
 */
class AssemblyInstancesTest {
    private fun workspace() = Workspace(Session(BracketModel.document(), BracketModel.TITLE))

    private fun Workspace.run(id: String) {
        val command = commands.single { it.id == id }
        assertTrue(command.available(this), "$id is offered")
        command.run(this)
    }

    @Test
    fun aPartIsCopiedAsAnInstanceThatUnlinksToACopyOfItsOwn() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val source = session.document.parts.single().id
        session.view.enterPart(null)
        session.view.select(Selection.Part(source))
        workspace.run(INSTANCE)
        val copy = session.document.parts.single { it.id != source }
        assertEquals(PartLink(source), copy.link, "linked to the part it was made from")
        assertEquals(Selection.Part(copy.id), session.view.selection, "selected, its name open to type")
        workspace.run(Commands.MAKE_INDEPENDENT)
        assertNull(session.document.part(copy.id).link, "unlinked, a part of its own")
        assertEquals(session.document.part(source).features, session.document.part(copy.id).features, "holding what it showed")
    }

    @Test
    fun anAssemblyIsAddedHoldsAPartAndIsCopiedAsAnInstanceThatUnlinks() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        session.addAssembly()
        val assembly = session.document.assemblies.single()
        assertEquals(ASSEMBLY, assembly.name)
        workspace.run(Commands.ADD_PART)
        val held = session.document.parts.single { it.assembly == assembly.id }
        session.view.enterPart(null)
        session.view.select(Selection.Assembly(assembly.id))
        workspace.run(INSTANCE)
        val copy = session.document.assemblies.single { it.id != assembly.id }
        assertEquals(assembly.id, assertNotNull(copy.link).source)
        assertTrue(session.document.parts.any { it.assembly == copy.id && it.link == PartLink(held.id) }, "holding an instance of its part")
        session.view.select(Selection.Assembly(copy.id))
        workspace.run(Commands.MAKE_INDEPENDENT)
        assertNull(session.document.assemblies.single { it.id == copy.id }.link)
        assertTrue(session.document.parts.filter { it.assembly == copy.id }.all { it.link == null }, "its part a copy of its own")
    }

    @Test
    fun anEditOfWhatAPartHoldsMakesNoPassOverTheInstances() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val bracket = session.document.parts.single()
        session.addAssembly()
        val assembly = session.document.assemblies.single()
        workspace.run(Commands.ADD_PART)
        session.view.enterPart(null)
        session.view.select(Selection.Assembly(assembly.id))
        workspace.run(INSTANCE)
        session.view.enterPart(bracket.id)
        val instancing = session.document.assemblies to session.document.places
        val passes = InstancesFollowed.passes
        val feature = bracket.features.first()
        repeat(3) { step -> session.update(feature.id) { it.copy(name = "${feature.name} $step") } }
        assertEquals("${feature.name} 2", session.document.part(bracket.id).features.first().name, "edited")
        assertEquals(passes, InstancesFollowed.passes, "passes over the instances for edits of what a part holds")
        assertEquals(instancing, session.document.assemblies to session.document.places, "the instances as they were")
    }
}
