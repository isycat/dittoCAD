package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.PartBoxes
import dittocad.model.evaluation.Volume
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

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
