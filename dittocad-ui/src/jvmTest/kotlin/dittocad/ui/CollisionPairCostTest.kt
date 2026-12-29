package dittocad.ui

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Each pair a search for collisions answers costs the same to take in, however many pairs there are: the answer kept,
 * and what no pair left reads let go, never every answer copied nor every pair left gone over (the RC buggy's 2,550
 * pairs went over them all after each).
 */
class CollisionPairCostTest {
    // [count] 10 mm cubes in a row, each half into the one before.
    private fun row(count: Int): Document = (1 until count).fold(
        Document().updatingPart(PartId("P1")) {
            it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        },
    ) { more, index ->
        more.addingPart("Cube $index").let { (next, part) ->
            next.updatingPart(part) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
                .let { Joining.placing(it, mapOf(part to Transform.translation(Vec3(5.0 * index, 0.0, 0.0)))) }
        }
    }

    private fun searched(count: Int): Colliding.Search {
        val opened = Session(row(count), "row")
        val search = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        while (!search.done) search.step()
        assertEquals(count - 1, search.found().collisions.size, "each cube collides with the one before")
        return search
    }

    /**
     * Cubes whose meshes show them deep in each other collide before a Boolean is run for them: each said to overlap at
     * once, and how much measured only once wanted, as much as measured outright: one shown or picked first, the rest
     * when every one is wanted, as while nothing else runs (decisions, 2026-12-02). The RC buggy's search spent nine
     * tenths of its time making the overlap of parts its meshes already showed collided, and then four tenths measuring.
     */
    @Test
    fun aCollisionItsMeshesShowIsToldAtOnceAndMeasuredOnlyOnceWanted() {
        val opened = Session(row(4), "row")
        val meshOf = { id: PartId, body: dittocad.kernel.topology.Body -> opened.resultOf(id).meshes.byBody[body]?.first }
        val search = Colliding.Search(
            opened.document,
            { opened.resultOf(it).evaluation },
            assertNotNull(opened.placing),
            before = null,
            meshOf = meshOf,
            meshTolerance = Session.CHORD_TOLERANCE,
        )
        val start = Booleans.runs
        while (!search.done) search.step()
        // Each cube only touches the one two along, which only the kernel tells from a thin overlap.
        assertEquals(start + 2, Booleans.runs, "no Boolean for what the meshes show, one for each pair that only touches")
        val told = search.found().collisions
        assertEquals(3, told.size, "each cube said to collide with the one before")
        assertTrue(told.all { it.volume.isNaN() }, "how much not yet measured")
        assertEquals(3, search.unmeasured)
        val picked = told[1]
        search.measureFirst(picked.a to picked.b)
        while (!search.done) search.step()
        assertEquals(start + 2 + 1, Booleans.runs, "the collision picked measured, and no other")
        assertEquals(
            listOf(500.0),
            search.found().collisions.map { it.volume }.filterNot(Double::isNaN).map {
                kotlin.math.round(it * 1e6) /
                    1e6
            },
        )
        search.measuringAll = true
        while (!search.done) search.step()
        assertEquals(start + 2 + 3, Booleans.runs, "each collision measured once")
        assertEquals(List(3) { 500.0 }, search.found().collisions.map { it.volume }.map { kotlin.math.round(it * 1e6) / 1e6 })
    }

    @Test
    fun eachPairAnsweredCostsTheSameAmongFewOrManyParts() {
        val few = searched(6)
        val many = searched(30)
        val perFew = few.goneOver.toDouble() / few.asked
        val perMany = many.goneOver.toDouble() / many.asked
        assertTrue(perMany <= 4.0, "a few things gone over a pair: $perMany among 30 cubes, $perFew among 6")
    }

    /**
     * What was read of a part's shapes is let go as soon as no pair being asked or asked next reads it, not kept to its
     * last pair: the pairs asked cheapest first, the RC buggy's search held most parts' curvature pieces at once.
     */
    @Test
    fun aPartIsLetGoOfOnceNoPairBeingAskedOrNextReadsIt() {
        val opened = Session(row(5), "row")
        val meshOf = { id: PartId, body: dittocad.kernel.topology.Body -> opened.resultOf(id).meshes.byBody[body]?.first }
        val search = Colliding.Search(
            opened.document,
            { opened.resultOf(it).evaluation },
            assertNotNull(opened.placing),
            before = null,
            meshOf = meshOf,
            meshTolerance = Session.CHORD_TOLERANCE,
        )
        var restedBeforeMeasuring = false
        while (!search.done) {
            search.step()
            val unmeasured = search.found().collisions.let { it.isNotEmpty() && it.all { collision -> collision.volume.isNaN() } }
            if (search.partsResting().isNotEmpty() && unmeasured) restedBeforeMeasuring = true
        }
        // Each pair is told to collide, then measured: before, no part was let go of till its pairs were measured too.
        assertTrue(restedBeforeMeasuring, "a part let go of between its pair's telling and its measuring")
        assertEquals(4, search.found().collisions.size, "the same answers")
    }

    private data class Work(val held: Int, val visited: Int, val asked: Int, val read: Int, val tallied: Int)

    private fun movingLinkedPair(size: Int): Work {
        val cube = Session(row(1), "cube").resultOf(PartId("P1"))
        val parts = (1..size).map { Part(PartId("P$it"), "Cube $it") }
        val (one, other) = parts.take(2).map { it.id }
        val joint = Joint("Held", PartFace.origin(one), PartFace.origin(other), JointKind.FIXED)
        val document = Document(parts = parts, nextPart = size + 1, joints = listOf(joint))
        val places = parts.mapIndexed { i, part ->
            val x = if (i < 2) 0.0 else 20.0 * (i / 2) + 5.0 * (i % 2)
            part.id to Transform.translation(Vec3.X * x)
        }.toMap()
        val start = Joining.placing(document, places)
        val moved = Joining.placing(start, mapOf(one to Transform.translation(Vec3.X * 22.5)))
        val made = parts.associate { it.id to cube.evaluation }
        val placed = JointPlacing.of(start, made::getValue, null, Units.shown)
        val again = JointPlacing.of(moved, made::getValue, placed, Units.shown, emptySet())
        assertEquals(22.5, again.joined.placements.getValue(other).point(Vec3.ZERO).x, Tolerance.DEFAULT.linear)
        val read = mutableListOf<PartId>()
        fun search(inDocument: Document, at: JointPlacing, before: Colliding?): Colliding.Search {
            val search = Colliding.Search(
                inDocument,
                { id -> made.getValue(id).also { read += id } },
                at,
                before,
                meshOf = { _, body -> cube.meshes.byBody[body]?.first },
                meshTolerance = Session.CHORD_TOLERANCE,
                madeFrom = made,
            )
            while (!search.done) search.step()
            assertEquals(0, search.unmeshed())
            return search
        }
        val before = search(start, placed, null).found()
        assertEquals(size / 2, before.collisions.size)
        read.clear()
        val edited = search(moved, again, before)
        val work = Work(edited.partsHeld, edited.pairsVisited, edited.asked, read.size, edited.partsTallied)
        assertTrue(read.all { it in parts.take(4).map(Part::id) })
        assertEquals(2, work.held)
        assertEquals(6, work.visited, "the old pair and five current pairs")
        assertEquals(5, work.asked, "the pair that still meets and the four new ones")
        assertEquals(4, work.tallied)
        val found = edited.found()
        val fresh = search(moved, JointPlacing.of(moved, made::getValue, null, Units.shown), null).found()
        assertEquals(fresh.collisions.map { it.a to it.b }, found.collisions.map { it.a to it.b })
        assertEquals(fresh.collisions.map { it.volume }, found.collisions.map { it.volume })
        assertEquals(size / 2 + 4, found.collisions.size)
        val last = found.collisions.last()
        assertSame(before.collisions.last(), last)
        edited.measureFirst(last.a to last.b)
        edited.step()
        assertEquals(500.0, edited.found().collisions.last().volume, 10.0 * 10.0 * Tolerance.DEFAULT.linear)
        assertTrue(last.volume.isNaN(), "the earlier snapshot stays unmeasured")
        val back = search(start, placed, edited.found())
        assertEquals(before.collisions.map { it.a to it.b }, back.found().collisions.map { it.a to it.b })
        assertEquals(1, back.asked)
        assertEquals(6, back.pairsVisited)
        return work
    }

    @Test
    fun aMovedJointEditsOnlyItsOldAndNewPairsAmongManyPendingMeasurements() {
        assertEquals(movingLinkedPair(10), movingLinkedPair(1000))
    }
}
