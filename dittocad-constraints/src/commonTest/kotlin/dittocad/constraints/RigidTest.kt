package dittocad.constraints

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Parts held fast to each other are placed as one, without solving: a STEP assembly of hundreds of products opens as as
 * many parts held by fixed joints, and an edit solves only the parts other joints hold.
 */
class RigidTest {
    private fun part(n: Int) = PartId("P$n")

    private fun origin(n: Int) = Reference.Point(part(n), Vec3.ZERO)

    /** Where part [n] stands from the first: along X and turned about Z, each its own way. */
    private fun relative(n: Int) = Transform.translation(Vec3(10.0 * n, n % 3 * 1.0, 0.0)) after Transform.rotation(Vec3.Z, 0.1 * n)

    /** [count] parts, every one held fast to the first where [relative] puts it, all starting where the first stands. */
    private fun heldFast(count: Int) = Assembly(
        placements = (1..count).associate { part(it) to Transform.IDENTITY },
        grounded = setOf(part(1)),
        relations = (2..count).map { Relation.Fixed(origin(1), origin(it), relative(it)) },
    )

    private fun assertAt(expected: Transform, actual: Transform, what: String) = listOf(Vec3.ZERO, Vec3.X, Vec3.Y).forEach {
        assertTrue(expected.point(it).distanceTo(actual.point(it)) < 1e-9, "$what: ${expected.point(it)} against ${actual.point(it)}")
    }

    @Test
    fun partsHeldFastArePlacedWithoutMeasuringAnyRelation() {
        for (count in listOf(30, 100, 500)) {
            val solver = AssemblySolver()
            val placed = assertIs<Placement.Solved>(solver.place(heldFast(count)))
            assertEquals(0, solver.measured, "$count parts held fast measure nothing")
            assertEquals(0, placed.freedom)
            (2..count).forEach { assertAt(relative(it), placed.placements.getValue(part(it)), "part $it of $count") }
        }
    }

    @Test
    fun onlyThePartsAnotherRelationHoldsAreSolved() {
        val costs = listOf(30, 100, 500).map { count ->
            val solver = AssemblySolver()
            val loose = PartId("loose")
            val fast = heldFast(count)
            // A loose part on the last part's top, its Z axis on the last's: it alone is solved for.
            val mated = fast.copy(
                placements = fast.placements + (loose to Transform.translation(Vec3(3.0, 4.0, 7.0))),
                relations = fast.relations + Relation.Mate(
                    Reference.PlaneFace(part(count), Vec3.ZERO, Vec3.Z),
                    Reference.PlaneFace(loose, Vec3.ZERO, -Vec3.Z),
                ) + Relation.Concentric(Reference.Axis(part(count), Vec3.ZERO, Vec3.Z), Reference.Axis(loose, Vec3.ZERO, Vec3.Z)),
            )
            val placed = assertIs<Placement.Solved>(solver.place(mated))
            assertEquals(1, placed.freedom, "the loose part turns about the axis")
            val at = placed.placements.getValue(loose).translation
            assertTrue(at.distanceTo(relative(count).translation) < 1e-6, "$at on part $count at ${relative(count).translation}")
            solver.measured
        }
        assertEquals(costs.first(), costs.last(), "as many measures for 500 parts as for 30: $costs")
    }

    @Test
    fun fixedRelationsThatDisagreeAreStillNamed() {
        val collision = Relation.Fixed(origin(2), origin(3), Transform.translation(Vec3(1.0, 0.0, 0.0)))
        val placed = assertIs<Placement.Conflict>(AssemblySolver().place(heldFast(3).let { it.copy(relations = it.relations + collision) }))
        assertTrue(placed.conflicting.isNotEmpty())
    }

    @Test
    fun aLoopOfFixedRelationsThatAgreesIsRedundant() {
        val loop = Relation.Fixed(origin(2), origin(3), relative(2).inverse() after relative(3))
        val placed = assertIs<Placement.Solved>(AssemblySolver().place(heldFast(3).let { it.copy(relations = it.relations + loop) }))
        assertEquals(listOf<Relation>(loop), placed.redundant)
    }

    @Test
    fun draggingAPartHeldToAnotherMovesBoth() {
        val pair = Assembly(
            placements = mapOf(part(1) to Transform.IDENTITY, part(2) to Transform.IDENTITY, part(3) to Transform.IDENTITY),
            grounded = setOf(part(1)),
            relations = listOf(Relation.Fixed(origin(2), origin(3), relative(3))),
        )
        val placed = AssemblySolver().drag(pair, part(3), Vec3.ZERO, Vec3(0.0, 0.0, 50.0))
        val two = placed.placements.getValue(part(2))
        assertAt(two after relative(3), placed.placements.getValue(part(3)), "still held")
        assertTrue(placed.placements.getValue(part(3)).translation.distanceTo(Vec3(0.0, 0.0, 50.0)) < 1e-3, "pulled to the target")
        assertAt(Transform.IDENTITY, placed.placements.getValue(part(1)), "the first stays")
    }
}
