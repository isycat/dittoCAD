package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.followedOnce
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.instancingAssembly
import dittocad.model.evaluation.instancingPart
import dittocad.model.evaluation.movingAssembly
import dittocad.model.evaluation.movingPart
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.removingAssembly
import dittocad.model.evaluation.removingPartKeepingInstances
import dittocad.model.evaluation.unlinkingAssembly
import dittocad.model.evaluation.unlinkingPart
import dittocad.model.evaluation.whyNotUnlinkable
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The owner, 2026-11-16: assemblies hold parts and other assemblies, as another app hold sub-assemblies, and
 * "we should be able to just make an instanced copy of an assembly/part/element", linked, "with unlink option as per normal".
 */
class AssembliesTest {
    private val first = PartId("P1")

    private fun plate(width: String) = ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "4 mm")

    private fun volume(document: Document, part: PartId) =
        MassProperties.of(Evaluator().evaluate(document, part).solids.values.single()).volume

    private fun near(expected: Double, actual: Double) = abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected))

    private fun at(document: Document, part: PartId): Vec3 = Joining.placementOf(document, part).translation

    private val along = Transform.translation(Vec3(50.0, 0.0, 0.0))

    /** A document of a base plate, 30 mm wide, in an assembly "Hinge" with a pin, 20 mm wide, standing 5 mm up. */
    private fun hinge(): Triple<Document, PartId, dittocad.model.document.AssemblyId> {
        val (withAssembly, hinge) = Document().updatingPart(first) { it.adding("base", plate("30 mm")).first }.addingAssembly("Hinge")
        val (withPin, pin) = withAssembly.addingPart("Pin", hinge)
        val placed = withPin.updatingPart(pin) { it.adding("pin", plate("20 mm")).first }.movingPart(first, hinge)
        return Triple(placed.copy(places = listOf(Joining.placeOf(pin, Transform.translation(Vec3(0.0, 0.0, 5.0))))), pin, hinge)
    }

    @Test
    fun anAssemblyHoldsPartsAndAssembliesInsideIt() {
        val (document, pin, hinge) = hinge()
        val (nested, outer) = document.addingAssembly("Machine")
        val moved = nested.movingAssembly(hinge, outer)
        assertEquals(setOf(first, pin), moved.partsWithin(outer).map { it.id }.toSet(), "the machine holds the hinge's parts")
        assertEquals(listOf(hinge, outer), moved.assembliesHolding(pin), "the pin is in the hinge, in the machine")
        assertEquals(moved, moved.movingAssembly(outer, hinge), "an assembly cannot go inside one inside it")
        val read = DocumentFormat.decode(DocumentFormat.encode(moved))
        assertEquals(moved.assemblies, read.assemblies, "the file keeps the assemblies")
        assertEquals(moved.parts.map { it.assembly }, read.parts.map { it.assembly }, "and which each part is in")
    }

    /**
     * The parts an assembly holds are those of the document asked, as an edit of one part leaves which parts there are
     * and where they are held: the edited part itself, not the one before. A part moved to another assembly, or an
     * assembly moved into another, is found where it is now.
     */
    @Test
    fun anAssemblyHoldsTheDocumentsOwnPartsAfterEachEditAndFollowsAPartMoved() {
        val (start, pin, _) = hinge()
        val (withOuter, outer) = start.addingAssembly("Machine")
        val (document, inner) = withOuter.addingAssembly("Arm", outer)
        val held = document.movingPart(first, inner).movingPart(pin, outer)
        assertEquals(listOf(first, pin), held.partsWithin(outer).map { it.id }, "the machine holds both parts, in order")
        assertEquals(listOf(first), held.partsWithin(inner).map { it.id }, "the arm holds the first")
        val edited = held.copy(parts = held.parts.map { if (it.id == first) it.adding("plate", plate("30 mm")).first else it })
        assertSame(edited.parts.first { it.id == first }, edited.partsWithin(inner).single(), "the part as this document has it")
        val moved = edited.movingPart(first, outer)
        assertEquals(emptyList(), moved.partsWithin(inner).map { it.id }, "the arm holds nothing once the part is moved out")
        assertEquals(listOf(first, pin), moved.partsWithin(outer).map { it.id })
        val apart = moved.movingAssembly(inner, null).movingPart(pin, inner)
        assertEquals(listOf(first), apart.partsWithin(outer).map { it.id }, "the machine no longer holds the arm's part")
    }

    @Test
    fun aPartInstanceIsMadeAsItsSourceFollowsItsEditsAndUnlinksToACopy() {
        val (document, pin, _) = hinge()
        val (withCopy, copy) = document.instancingPart(pin, "Pin 2", along)
        assertEquals(PartLink(pin), withCopy.part(copy).link)
        assertEquals(emptyList(), withCopy.part(copy).features, "an instance holds nothing of its own")
        assertTrue(near(20.0 * 10.0 * 4.0, volume(withCopy, copy)), "made as its source is made")
        assertEquals(Vec3(50.0, 0.0, 5.0), at(withCopy, copy), "standing where it was put, beside the pin")
        val wider = withCopy.updatingPart(pin) { part -> part.updating(part.features.single().id) { it.copy(definition = plate("25 mm")) } }
        assertTrue(near(25.0 * 10.0 * 4.0, volume(wider, copy)), "an edit of the source shows in the instance")
        val unlinked = assertNotNull(wider.unlinkingPart(copy))
        assertNull(unlinked.part(copy).link)
        val narrower = unlinked.updatingPart(pin) { part ->
            part.updating(part.features.single().id) { it.copy(definition = plate("5 mm")) }
        }
        assertTrue(near(25.0 * 10.0 * 4.0, volume(narrower, copy)), "unlinked, it keeps what it was and no longer follows")
        assertEquals(Vec3(50.0, 0.0, 5.0), at(unlinked, copy), "and stays where it stood")
    }

    @Test
    fun removingASourcePartLeavesItsInstancesAsCopies() {
        val (document, pin, _) = hinge()
        val (withCopy, copy) = document.instancingPart(pin, "Pin 2", along)
        val removed = withCopy.removingPartKeepingInstances(pin)
        assertNull(removed.part(copy).link)
        assertTrue(near(20.0 * 10.0 * 4.0, volume(removed, copy)), "the instance keeps what it showed")
    }

    @Test
    fun anAssemblyInstanceHoldsAnInstanceOfEverythingItsSourceHoldsAndFollowsIt() {
        val (document, pin, hinge) = hinge()
        val (withCopy, copy) = document.instancingAssembly(hinge, "Hinge 2", along)
        val held = withCopy.parts.filter { it.assembly == copy }
        assertEquals(setOf(first, pin), held.map { it.link?.source }.toSet(), "an instance of each of the hinge's parts")
        val pinCopy = held.single { it.link?.source == pin }.id
        assertEquals(Vec3(50.0, 0.0, 5.0), at(withCopy, pinCopy), "standing as the hinge stands them, moved by the link")
        assertTrue(near(20.0 * 10.0 * 4.0, volume(withCopy, pinCopy)))
        // A part added to the hinge appears in its instance.
        val (grown, washer) = withCopy.addingPart("Washer", hinge)
        val following = grown.followingInstances()
        assertTrue(following.parts.any { it.assembly == copy && it.link?.source == washer }, "the instance follows what the hinge holds")
        // A part taken out of the hinge goes from its instance.
        val shrunk = following.removingPartKeepingInstances(washer)
        assertTrue(shrunk.parts.none { it.assembly == copy && it.link?.source == washer })
        // A sub-assembly of the hinge is held, as an instance, in the hinge's instance.
        val (withSub, sub) = shrunk.addingAssembly("Leaf", hinge)
        val (withLeaf, leaf) = withSub.addingPart("Leaf plate", sub)
        val nested = withLeaf.updatingPart(leaf) { it.adding("leaf", plate("15 mm")).first }.followingInstances()
        val subCopy = nested.assemblies.single { it.parent == copy && it.link?.source == sub }
        assertTrue(nested.parts.any { it.assembly == subCopy.id && it.link?.source == leaf }, "the leaf's plate is in the leaf's instance")
        // An edit of a part's features changes nothing an instance holds: the document followed is the very document.
        val edited = nested.updatingPart(leaf) { it.adding("more", plate("5 mm")).first }
        assertSame(edited, edited.followedOnce(), "nothing to follow: the document itself, nothing made anew")
    }

    @Test
    fun anAssemblyInstanceUnlinksToAnAssemblyOfItsOwn() {
        val (document, pin, hinge) = hinge()
        val (withScrew, screw) = document.instancingPart(pin, "Screw", Transform.IDENTITY)
        val (withCopy, copy) = withScrew.movingPart(screw, hinge).instancingAssembly(hinge, "Hinge 2", along)
        val pinCopy = withCopy.parts.single { it.assembly == copy && it.link?.source == pin }.id
        assertTrue(withCopy.whyNotUnlinkable(pinCopy)!!.contains("Hinge 2"), "a part of an assembly instance is unlinked with it")
        val unlinked = assertNotNull(withCopy.unlinkingAssembly(copy))
        assertNull(unlinked.assemblies.single { it.id == copy }.link)
        val parts = unlinked.parts.filter { it.assembly == copy }
        assertEquals(3, parts.size)
        assertNull(unlinked.part(pinCopy).link, "a part the hinge holds is a copy of its own")
        assertEquals(PartLink(pin), parts.single { it.name == "Screw" }.link, "an instance the hinge holds stays one")
        assertEquals(Vec3(50.0, 0.0, 5.0), at(unlinked, pinCopy), "where it stood")
        val grown = unlinked.addingPart("Washer", hinge).first.followingInstances()
        assertEquals(parts.size, grown.parts.count { it.assembly == copy }, "and no longer follows")
    }

    @Test
    fun removingAnAssemblyLeavesItsInstancesAsAssembliesOfTheirOwn() {
        val (document, pin, hinge) = hinge()
        val (withCopy, copy) = document.instancingAssembly(hinge, "Hinge 2", along)
        val removed = withCopy.removingAssembly(hinge)
        assertTrue(removed.parts.none { it.id == pin }, "the hinge's parts go with it")
        val kept = removed.parts.filter { it.assembly == copy }
        assertEquals(2, kept.size, "its instance keeps both parts")
        assertTrue(kept.all { it.link == null }, "as copies of their own")
    }
}
