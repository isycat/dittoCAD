package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.model.evaluation.Member
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.levelOf
import dittocad.model.evaluation.membersOf
import dittocad.model.evaluation.placingMember
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Parts and assemblies stand in one order at each level of the document, set where their rows are carried to (report
 * 578, format 111): a part can go after an assembly, and into one; an assembly never into itself. A file without places
 * lists parts before assemblies, each in the order it holds them, as before.
 */
class MemberOrderTest {
    private val document = Document.of(Part(name = "bracket")).let { one ->
        val (withSub, sub) = one.addingAssembly("Blocage vertical")
        val (withInner, _) = withSub.addingAssembly("Inner", sub)
        withInner.addingPart("41 - Ressort").first
    }
    private val bracket = Member.OfPart(document.parts[0].id)
    private val spring = Member.OfPart(document.parts[1].id)
    private val sub = Member.OfAssembly(document.assemblies[0].id)
    private val inner = Member.OfAssembly(document.assemblies[1].id)

    @Test
    fun withoutPlacesPartsComeFirstInTheOrderTheDocumentHoldsThem() {
        assertEquals(listOf(bracket, spring, sub), document.membersOf(null))
        assertEquals(listOf(inner), document.membersOf(sub.id))
    }

    @Test
    fun aMemberGoesWhereItIsPutAndTheOrderIsKeptInTheFile() {
        val after = checkNotNull(document.placingMember(spring, null, 3))
        assertEquals(listOf(bracket, sub, spring), after.membersOf(null), "a part after an assembly")
        val read = DocumentFormat.decode(DocumentFormat.encode(after))
        assertEquals(listOf(bracket, sub, spring), read.membersOf(null), "kept in the file")
        val into = checkNotNull(after.placingMember(spring, sub.id, 0))
        assertEquals(sub.id, into.levelOf(spring))
        assertEquals(listOf(spring, inner), into.membersOf(sub.id), "into the assembly, first in it")
        assertEquals(listOf(bracket, sub), into.membersOf(null))
    }

    @Test
    fun nothingChangedOrAnAssemblyIntoItselfIsNoMove() {
        assertNull(document.placingMember(bracket, null, 0), "where it stands already")
        assertNull(document.placingMember(sub, inner.id, 0), "an assembly never goes inside itself")
    }
}
