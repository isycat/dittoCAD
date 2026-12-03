package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.PatternWay
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.assembly
import dittocad.model.evaluation.dissolvingPattern
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.instancingPart
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.movingPart
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.patternHolding
import dittocad.model.evaluation.patterningParts
import dittocad.model.evaluation.removingAssembly
import dittocad.model.evaluation.settingPatternWay
import dittocad.model.evaluation.unlinkingAssembly
import dittocad.model.evaluation.unlinkingPart
import dittocad.model.evaluation.whyNotUnlinkable
import dittocad.model.evaluation.whyNotUnlinkableAssembly
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Patterns of parts (the coordinator, from the roadmap: "pattern/mirror links"): parts repeated in a row or round an
 * axis as linked instances, each copy placed from its source's place, so moving or changing the source moves and
 * changes every copy, and the count adds or takes copies away.
 */
class PartPatternTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A base, which stays put as the first part does, and a 10 x 10 x 10 block as part two, which is patterned. */
    private fun block(): Document = Document().updatingPart(PartId("P1")) {
        it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
    }.addingPart("Block").let { (document, block) ->
        document.updatingPart(block) { it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
    }

    private fun row(count: Int, spacing: String = "15 mm") = PatternWay.Row(listOf(1.0, 0.0, 0.0), spacing, count)

    private fun near(a: Vec3, b: Vec3) = (a - b).length < 1e-6

    private fun Document.copiesAt(): List<Vec3> = patterns.single().copies.map { Joining.placementOf(this, it.part).point(Vec3.ZERO) }

    @Test
    fun aRowOfThreeMakesTwoLinkedCopiesAtTheSpacing() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        val copies = patterned.patterns.single().copies
        assertEquals(listOf(1, 2), copies.map { it.step })
        copies.forEach { assertEquals(PartLink(p2), patterned.part(it.part).link, "a linked instance of the source") }
        val at = patterned.copiesAt()
        assertTrue(near(at[0], Vec3(15.0, 0.0, 0.0)) && near(at[1], Vec3(30.0, 0.0, 0.0)), "at the spacing along X: $at")
    }

    @Test
    fun movingTheSourceMovesEveryCopy() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        val moved = Joining.placing(patterned, mapOf(p2 to Transform.translation(Vec3(0.0, 5.0, 2.0))))
        val at = moved.copiesAt()
        assertTrue(near(at[0], Vec3(15.0, 5.0, 2.0)) && near(at[1], Vec3(30.0, 5.0, 2.0)), "following the source: $at")
    }

    @Test
    fun theCountAddsAndTakesAwayCopies() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        val five = patterned.settingPatternWay("Pattern", row(5))
        assertEquals(listOf(1, 2, 3, 4), five.patterns.single().copies.map { it.step })
        assertEquals(6, five.parts.size)
        val two = five.settingPatternWay("Pattern", row(2))
        assertEquals(listOf(1), two.patterns.single().copies.map { it.step })
        assertEquals(3, two.parts.size, "the copies past the count are gone")
        assertEquals(patterned.patterns.single().copies.first().part, two.patterns.single().copies.single().part, "the first copy kept")
    }

    @Test
    fun aRoundPatternTurnsEachCopyAboutTheAxis() {
        val way = PatternWay.Round(listOf(0.0, 0.0, 0.0), listOf(0.0, 0.0, 1.0), "90 deg", 4)
        val patterned = Joining.placing(block(), mapOf(p2 to Transform.translation(Vec3(20.0, 0.0, 0.0))))
            .patterningParts(listOf(p2), "Round", way)
        val at = patterned.copiesAt()
        assertEquals(3, at.size)
        listOf(Vec3(0.0, 20.0, 0.0), Vec3(-20.0, 0.0, 0.0), Vec3(0.0, -20.0, 0.0)).zip(at).forEach { (expected, found) ->
            assertTrue(near(expected, found), "a quarter turn each: $found, not $expected")
        }
        val turned = Joining.placementOf(patterned, patterned.patterns.single().copies.first().part)
        assertTrue(near(turned.direction(Vec3.X), Vec3.Y), "turned as well as moved")
    }

    @Test
    fun aCopyIsNotUnlinkedUntilThePatternIsDissolved() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        val copy = patterned.patterns.single().copies.first().part
        assertNotNull(patterned.whyNotUnlinkable(copy))
        assertNull(patterned.unlinkingPart(copy))
        val dissolved = patterned.dissolvingPattern("Pattern")
        assertTrue(dissolved.patterns.isEmpty())
        assertNull(dissolved.patternHolding(copy))
        assertEquals(4, dissolved.parts.size, "its copies left where they stand")
        assertNotNull(dissolved.unlinkingPart(copy))
    }

    @Test
    fun removingTheSourceRemovesThePatternAndRemovingACopyDropsIt() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        val copy = patterned.patterns.single().copies.first().part
        assertEquals(listOf(2), patterned.removingPart(copy).patterns.single().copies.map { it.step })
        assertTrue(patterned.removingPart(p2).patterns.isEmpty())
    }

    @Test
    fun aPatternIsWrittenAndReadBack() {
        val patterned = block().patterningParts(listOf(p2), "Pattern", row(3))
        assertEquals(patterned.patterns, DocumentFormat.decode(DocumentFormat.encode(patterned)).patterns)
    }

    /** [block] with the block moved into an assembly, Sub, beside a second block of its own. */
    private fun subAssembly(): Pair<Document, AssemblyId> {
        val (withSub, sub) = block().addingAssembly("Sub")
        val (two, other) = withSub.movingPart(p2, sub).addingPart("Other", sub)
        val placed = two.updatingPart(other) {
            it.adding(
                "other",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("0 mm", "20 mm", "0 mm")),
            )
                .first
        }
        return placed to sub
    }

    @Test
    fun anAssemblyPatternedMakesAssemblyInstancesEachHoldingItsPartsMovedByTheStep() {
        val (document, sub) = subAssembly()
        val patterned = document.patterningParts(emptyList(), "Pattern", row(3), assemblies = listOf(sub))
        val copies = patterned.patterns.single().assemblyCopies
        assertEquals(listOf(1, 2), copies.map { it.step })
        copies.forEach { copy ->
            assertEquals(sub, assertNotNull(patterned.assembly(copy.assembly).link).source)
            val held = patterned.partsWithin(copy.assembly)
            assertEquals(2, held.size, "an instance of each of Sub's parts")
            val block = held.single { it.link == PartLink(p2) }
            assertTrue(near(Joining.placementOf(patterned, block.id).point(Vec3.ZERO), Vec3(15.0 * copy.step, 0.0, 0.0)))
        }
    }

    @Test
    fun movingAPartOfThePatternedAssemblyMovesItInEveryCopyAndTheCountTakesCopiesAway() {
        val (document, sub) = subAssembly()
        val patterned = document.patterningParts(emptyList(), "Pattern", row(3), assemblies = listOf(sub))
        val moved = Joining.placing(patterned, mapOf(p2 to Transform.translation(Vec3(0.0, 0.0, 7.0)))).followingInstances()
        val second = moved.patterns.single().assemblyCopies.single { it.step == 2 }.assembly
        val block = moved.partsWithin(second).single { it.link == PartLink(p2) }
        assertTrue(near(Joining.placementOf(moved, block.id).point(Vec3.ZERO), Vec3(30.0, 0.0, 7.0)), "following the source")
        val two = moved.settingPatternWay("Pattern", row(2))
        assertEquals(listOf(1), two.patterns.single().assemblyCopies.map { it.step })
        assertTrue(two.assemblies.none { it.id == second }, "the copy past the count is gone")
        assertEquals(2 + 2 + 1, two.parts.size, "the base, Sub's two and one copy's two")
    }

    @Test
    fun anAssemblyCopyIsNotUnlinkedAndRemovingTheSourceUnlinksTheCopies() {
        val (document, sub) = subAssembly()
        val patterned = document.patterningParts(emptyList(), "Pattern", row(3), assemblies = listOf(sub))
        val copy = patterned.patterns.single().assemblyCopies.first().assembly
        assertNotNull(patterned.whyNotUnlinkableAssembly(copy))
        val removed = patterned.removingAssembly(sub)
        assertTrue(removed.patterns.isEmpty())
        assertNull(removed.assembly(copy).link, "unlinked, keeping what it showed")
        assertEquals(2, removed.partsWithin(copy).size)
    }

    @Test
    fun aMirrorMakesTheSourcesMirrorImageStandingReflectedInThePlaneAndFollowingIt() {
        // The block turned 30 degrees about Z, so its image is no mere copy moved.
        val turned = Transform.translation(Vec3(2.0, 3.0, 0.0)) after Transform.rotation(Vec3.Z, PI / 6.0)
        val start = Joining.placing(block(), mapOf(p2 to turned))
        val mirrored = start.patterningParts(listOf(p2), "Mirror", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm"))
        val image = mirrored.patterns.single().copies.single().part
        assertTrue(mirrored.isMirrorImage(image))
        assertEquals(PartLink(p2, mirrored = true), mirrored.part(image).link)
        val evaluator = Evaluator()
        fun cornersOf(part: PartId) = evaluator.evaluate(mirrored, part).solids.values.single().let { body ->
            assertTrue(body.properties.volume > 0.0, "a solid, its faces facing out")
            body.vertices.map { Joining.placementOf(mirrored, part).point(it.position) }
        }
        val reflected = cornersOf(p2).map { Vec3(40.0 - it.x, it.y, it.z) }
        val found = cornersOf(image)
        assertEquals(reflected.size, found.size)
        reflected.forEach { corner -> assertTrue(found.any { near(it, corner) }, "$corner reflected in x = 20: $found") }
        assertNotNull(mirrored.whyNotUnlinkable(image), "a pattern's copy until the pattern is dissolved")
    }

    @Test
    fun aMirrorImageInstancedIsAMirrorImageToo() {
        val mirrored = block().patterningParts(listOf(p2), "Mirror", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm"))
        val image = mirrored.patterns.single().copies.single().part
        val (again, copy) = mirrored.instancingPart(image, "Again", Transform.translation(Vec3(0.0, 50.0, 0.0)))
        assertTrue(again.isMirrorImage(copy))
        assertTrue(!again.isMirrorImage(p2))
    }

    @Test
    fun anAssemblyMirroredHoldsTheMirrorImageOfEachOfItsPartsStandingReflected() {
        val (document, sub) = subAssembly()
        val mirrored = document.patterningParts(emptyList(), "Mirror", PatternWay.Mirror(listOf(0.0, 1.0, 0.0), "40 mm"), listOf(sub))
        val copy = mirrored.patterns.single().assemblyCopies.single().assembly
        assertTrue(assertNotNull(mirrored.assembly(copy).link).mirrored)
        val evaluator = Evaluator()
        fun cornersOf(part: PartId) = evaluator.evaluate(mirrored, part).solids.values.single().let { body ->
            assertTrue(body.properties.volume > 0.0, "a solid, its faces facing out")
            body.vertices.map { Joining.placementOf(mirrored, part).point(it.position) }
        }
        mirrored.partsWithin(sub).forEach { source ->
            val image = mirrored.partsWithin(copy).single { it.link?.source == source.id }
            assertTrue(mirrored.isMirrorImage(image.id))
            val found = cornersOf(image.id)
            cornersOf(source.id).map { Vec3(it.x, 80.0 - it.y, it.z) }.forEach { corner ->
                assertTrue(found.any { near(it, corner) }, "$corner reflected in y = 40: $found")
            }
        }
    }

    @Test
    fun aMirroredAssemblyUnlinkedKeepsItsPartsMirrorImages() {
        val (document, sub) = subAssembly()
        val mirrored = document.patterningParts(emptyList(), "Mirror", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "30 mm"), listOf(sub))
        val copy = mirrored.patterns.single().assemblyCopies.single().assembly
        val unlinked = assertNotNull(mirrored.dissolvingPattern("Mirror").unlinkingAssembly(copy))
        assertNull(unlinked.assembly(copy).link)
        assertTrue(unlinked.partsWithin(copy).all { unlinked.isMirrorImage(it.id) }, "still the mirror images, where they stood")
    }

    @Test
    fun aMirrorImageUnlinkedIsAPartOfItsOwnMadeReflectedStandingWhereItStood() {
        val mirrored = block().patterningParts(listOf(p2), "Mirror", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm"))
        val image = mirrored.patterns.single().copies.single().part
        val freed = mirrored.dissolvingPattern("Mirror")
        val unlinked = assertNotNull(freed.unlinkingPart(image))
        val own = unlinked.part(image)
        assertNull(own.link)
        assertTrue(own.reflected)
        assertEquals(unlinked.part(p2).features, own.features, "holding what its source is made of")
        assertTrue(unlinked.isMirrorImage(image))
        val evaluator = Evaluator()
        fun cornersOf(document: Document) = evaluator.evaluate(document, image).solids.values.single().vertices
            .map { Joining.placementOf(document, image).point(it.position) }
        val before = cornersOf(freed)
        val after = cornersOf(unlinked)
        before.forEach { corner -> assertTrue(after.any { near(it, corner) }, "where it stood: $corner") }
        // An instance of it is a mirror image too; a mirror of it is not.
        val (instanced, copy) = unlinked.instancingPart(image, "Again", Transform.IDENTITY)
        assertTrue(instanced.isMirrorImage(copy))
        val back = unlinked.patterningParts(listOf(image), "Back", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm"))
        assertTrue(!back.isMirrorImage(back.patterns.single { it.name == "Back" }.copies.single().part))
    }

    @Test
    fun aPartMadeReflectedShowsItsSketchesAndConstructionReflectedWithItsVolumes() {
        val made = Document().updatingPart(p1) { part ->
            part.adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm")),
            )
                .first.adding("sketch", SketchFeature(SketchDefinition(SketchPlane.YZ, origin = listOf("30 mm", "0 mm", "0 mm")))).first
        }
        val sketch = made.part(p1).features.single { it.definition is SketchFeature }.id
        val reflected = made.copy(parts = made.parts.map { if (it.id == p1) it.copy(reflected = true) else it })
        val plain = Evaluator().evaluate(made, p1)
        val shown = Evaluator().evaluate(reflected, p1)
        assertTrue(shown.solids.values.single().vertices.all { it.position.x <= -20.0 + 1e-9 }, "the volume reflected in YZ")
        val (before, after) = listOf(plain, shown).map { assertNotNull(it.sketches[sketch]).frame }
        assertTrue(near(after.origin, Vec3(-before.origin.x, before.origin.y, before.origin.z)), "the sketch where its volume went: $after")
        val point = before.toWorld(Vec3(3.0, 4.0, 0.0))
        assertTrue(near(after.toWorld(Vec3(3.0, 4.0, 0.0)), Vec3(-point.x, point.y, point.z)), "each point of it reflected")
    }
}
