package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.PartBoxes
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.edited
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * Change isolation for the collision search: the pairs of parts whose boxes meet are found again only for the parts an edit
 * made anew or moved, and come to the pairs found from nothing.
 */
class PartBoxesTest {
    private val cube: Body = (Solids.box(Vec3(10.0, 10.0, 10.0), "cube") as Outcome.Done).value

    private fun documentOf(count: Int) = Document(parts = (1..count).map { Part(PartId("P$it"), "Part $it") }, nextPart = count + 1)

    private fun at(random: Random) = Transform.translation(Vec3(random.nextDouble(0.0, 60.0), random.nextDouble(0.0, 60.0), 0.0))

    @Test
    fun anEditHoldsOnlyWhatItChangedAgainstTheOthersAndFindsThePairsAFreshSearchFinds() {
        val random = Random(SEED)
        val document = documentOf(PARTS)
        // Each part made as an object of its own: a part made anew is a new one.
        val made = document.parts.associate { it.id to Any() }.toMutableMap()
        val placements = document.parts.associate { it.id to at(random) }.toMutableMap()
        val bodies = { _: PartId -> listOf(Volume.of(cube)) }
        var before = PartBoxes.of(document, made::getValue, bodies, placements)
        assertEquals(PARTS, before.partsHeld, "every part held against the others at first")
        repeat(EDITS) { edit ->
            val changed = document.parts.shuffled(random).take(1 + edit % 3).map { it.id }
            changed.forEachIndexed { k, id -> if (k % 2 == 0) placements[id] = at(random) else made[id] = Any() }
            val again = PartBoxes.of(document, made::getValue, bodies, placements, before)
            val fresh = PartBoxes.of(document, made::getValue, bodies, placements)
            assertEquals(fresh.pairs, again.pairs, "the pairs after edit $edit, in the same order")
            assertEquals(changed.size, again.partsHeld, "only what edit $edit changed held against the others")
            before = again
        }
        val unchanged = PartBoxes.of(document, made::getValue, bodies, placements, before)
        assertEquals(0, unchanged.partsHeld, "nothing changed, nothing held")
        val fewer = document.copy(parts = document.parts.drop(1))
        assertEquals(
            PartBoxes.of(fewer, made::getValue, bodies, placements).pairs,
            PartBoxes.of(fewer, made::getValue, bodies, placements, before).pairs,
            "a part taken away takes its pairs",
        )
    }

    /** The boxes an edit meets moving one part about its corner of a grid of [side] by [side] parts, each beside the next. */
    private fun metMoving(side: Int): List<Int> {
        val document = documentOf(side * side)
        val made = document.parts.associate { it.id to Any() }
        val placements = document.parts.withIndex().associate { (k, part) ->
            part.id to Transform.translation(Vec3(SPACING * (k % side), SPACING * (k / side), 0.0))
        }.toMutableMap()
        val bodies = { _: PartId -> listOf(Volume.of(cube)) }
        var boxes = PartBoxes.of(document, made::getValue, bodies, placements)
        val moved = document.parts.first().id
        return (1..EDITS).map { step ->
            placements[moved] = Transform.translation(Vec3(step % 3 * NUDGE, step % 2 * NUDGE, 0.0))
            val again = PartBoxes.of(document, made::getValue, bodies, placements, boxes)
            assertEquals(PartBoxes.of(document, made::getValue, bodies, placements).pairs, again.pairs, "the pairs after step $step")
            boxes = again
            again.boxesMet
        }
    }

    @Test
    fun movingAPartMeetsAsManyKeptBoxesAmongFortyPartsAsAmongFourThousand() {
        val (few, many) = metMoving(FEW_SIDE) to metMoving(MANY_SIDE)
        assertEquals(few, many, "boxes met moving one part among ${FEW_SIDE * FEW_SIDE} and ${MANY_SIDE * MANY_SIDE} parts")
    }

    @Test
    fun onlyPairsOfTheMovedPartAndItsJointPartnerChangeOrder() {
        for (size in listOf(10, 1000)) {
            val document = documentOf(size)
            val (one, other) = document.parts.take(2).map { it.id }
            val joint = Joint("Held", PartFace.origin(one), PartFace.origin(other), JointKind.FIXED)
            val places = document.parts.mapIndexed { i, part -> part.id to Transform.translation(Vec3.X * (20.0 * (i / 2))) }.toMap()
            val start = Joining.placing(document.copy(joints = listOf(joint)), places)
            val bodies = { _: PartId -> listOf(Volume.of(cube)) }
            val made = start.partsById
            val joined = Joining.placed(start, bodies, emptyMap())
            val before = PartBoxes.of(start, made::getValue, bodies, joined.placements, made = made)
            val moved = Joining.placing(start, mapOf(one to Transform.translation(Vec3.X * 20.0)))
            val again = assertNotNull(Joining.placedAgain(moved, bodies, emptyMap(), joined, setOf(one)))
            assertEquals(20.0, again.placements.getValue(other).point(Vec3.ZERO).x, Joining.TOLERANCE)
            val read = mutableListOf<PartId>()
            val madeOf = { id: PartId -> made.getValue(id).also { read += id } }
            val after = PartBoxes.of(moved, madeOf, bodies, again.placements, before, made)
            val fresh = PartBoxes.of(moved, made::getValue, bodies, Joining.placed(moved, bodies, emptyMap()).placements)
            assertEquals(fresh.pairs.toList(), after.pairs)
            assertEquals(fresh.paired, after.paired)
            assertEquals(size / 2, before.pairs.size)
            assertEquals(size / 2 + 4, after.pairs.size)
            assertEquals(listOf(one, other), read.sortedBy(document.partPlaces::getValue))
            assertEquals(4, after.pairsEdited)
            assertSame(before.pairs.last(), after.pairs.last())
        }
    }

    @Test
    fun anEditReadsBodiesOnlyForThePartThatMovedEvenWhenEveryPartHasAPartner() {
        for (size in listOf(10, 1000)) {
            val document = documentOf(size)
            val made = document.partsById
            val volume = Volume.of(cube)
            val places = document.parts.mapIndexed { i, part -> part.id to Transform.translation(Vec3.X * (20.0 * (i / 2))) }.toMap()
            val before = Interference.candidates(document, { listOf(volume) }, places, madeOf = made::getValue, made = made)
            val one = document.parts.first().id
            val moved = places.edited(mapOf(one to Transform.translation(Vec3.X * 21.0)))
            val read = mutableListOf<PartId>()
            val after = Interference.candidates(
                document,
                { id -> listOf(volume).also { read += id } },
                moved,
                madeOf = made::getValue,
                before = before.boxes,
                made = made,
            )
            val fresh = Interference.candidates(document, { listOf(volume) }, moved)
            assertEquals(fresh.pairs.toList(), after.pairs)
            val pair = one to document.parts[2].id
            val reference = assertNotNull(fresh.collisionOf(pair))
            assertEquals(reference.volume, assertNotNull(after.collisionOf(pair)).volume)
            assertEquals(listOf(one), read)
            assertEquals(1, after.boxes.partsHeld)
        }
    }

    @Test
    fun takingOutAPartAndPuttingAnotherLastKeepsTheSurvivingPairs() {
        val document = documentOf(4)
        val made = document.partsById
        val bodies = { _: PartId -> listOf(Volume.of(cube)) }
        val placements = emptyMap<PartId, Transform>()
        val before = PartBoxes.of(document, made::getValue, bodies, placements, made = made)
        val gone = document.parts[1].id
        val fewer = document.removingPart(gone)
        val kept = made.edited(mapOf(gone to null))
        val after = PartBoxes.of(fewer, kept::getValue, bodies, placements, before, kept)
        assertEquals(document.parts.map { it.id }.toSet() - gone, after.paired)
        assertEquals(3, after.pairsEdited)
        assertSame(before.pairs.last(), after.pairs.last())
        val (more, id) = fewer.addingPart("Last")
        val added = kept.edited(mapOf(id to more.parts.last()))
        val updated = PartBoxes.of(more, added::getValue, bodies, placements, after, added)
        val expected = more.parts.flatMapIndexed { i, a -> more.parts.drop(i + 1).map { b -> a.id to b.id } }
        assertEquals(expected, updated.pairs.toList())
        assertEquals(expected, updated.pairs.indices.map { updated.pairs[it] })
        assertEquals(3, updated.pairsEdited)
    }

    @Test
    fun reorderingUnmovedPartsStillOrdersPairsByTheNewDocument() {
        val document = documentOf(4)
        val made = document.partsById
        val bodies = { _: PartId -> listOf(Volume.of(cube)) }
        val placements = emptyMap<PartId, Transform>()
        val before = PartBoxes.of(document, made::getValue, bodies, placements, made = made)
        val reversed = document.copy(parts = document.parts.reversed())
        val after = PartBoxes.of(reversed, made::getValue, bodies, placements, before, made)
        val expected = reversed.parts.flatMapIndexed { i, a -> reversed.parts.drop(i + 1).map { b -> a.id to b.id } }
        assertEquals(expected, after.pairs.toList())
        assertEquals(0, after.partsHeld)
    }

    private companion object {
        const val PARTS = 60
        const val EDITS = 30
        const val SEED = 7
        const val SPACING = 9.0
        const val NUDGE = 0.5
        const val FEW_SIDE = 6
        const val MANY_SIDE = 64
    }
}
