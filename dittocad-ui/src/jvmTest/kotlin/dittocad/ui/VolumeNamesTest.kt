package dittocad.ui

import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A volume is named as the elements panel names what it is, everywhere it is named: the one volume of a script by its
 * element's name now (a pasted copy's, a renamed one's), never the name written in the script; the solid a composite
 * element's Combine children made by that element's name.
 */
class VolumeNamesTest {
    private val script = "volume(\"block\", box(40.mm, 40.mm, 20.mm))\n"

    // The script's element, then its copy, which keeps the script word for word but has a name of its own, apart.
    private fun part(): Part = Part().adding("blockz", CodeFeature(script)).first
        .adding("block 2", CodeFeature(script, origin = listOf("60 mm", "0 mm", "0 mm"))).first

    @Test
    fun theOneVolumeOfAScriptIsNamedAfterItsElementAsItIsNow() {
        val session = Session(Document.of(part()), "names")
        val names = session.evaluation.bodies.keys.sorted().map { bodyName(session, it.value) }
        assertEquals(listOf("blockz", "block 2"), names)
    }

    @Test
    fun aScriptsSeveralVolumesKeepTheNamesTheyWereDeclaredUnder() {
        val two = "volume(\"lid\", box(10.mm, 10.mm, 2.mm))\nvolume(\"base\", box(10.mm, 10.mm, 5.mm).move(20.mm, 0.mm, 0.mm))\n"
        val session = Session(Document.of(Part().adding("box", CodeFeature(two)).first), "names")
        assertEquals(setOf("lid", "base"), session.evaluation.bodies.keys.map { bodyName(session, it.value) }.toSet())
    }

    @Test
    fun theSolidAnElementCombinesIsNamedAfterTheElement() {
        val touching = Part().adding("blockz", CodeFeature(script)).first
            .adding("block 2", CodeFeature(script, origin = listOf("40 mm", "0 mm", "0 mm"))).first
        val session = Session(Document.of(touching), "names")
        session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
        session.group()
        val element = session.part.elements.single()
        val solid = session.evaluation.bodies.keys.single()
        assertEquals(element.name, bodyName(session, solid.value))
    }
}
