package dittocad.constraints

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A block sliding along a rail between stops: dragged past one, it stops there. */
class SlideLimitTest {
    private val rail = PartId("rail")
    private val block = PartId("block")

    // The block's underside on the rail's top, its side against the rail's back wall: free to slide along X alone.
    private val relations = listOf(
        Relation.Mate(Reference.PlaneFace(rail, Vec3(0.0, 0.0, 10.0), Vec3.Z), Reference.PlaneFace(block, Vec3.ZERO, -Vec3.Z)),
        Relation.Mate(Reference.PlaneFace(rail, Vec3(0.0, 20.0, 0.0), -Vec3.Y), Reference.PlaneFace(block, Vec3(0.0, 10.0, 0.0), Vec3.Y)),
    )

    // The rail's end at x = 0 facing +X, and the block's corner: it may lie from 5 to 40 along the rail.
    private val stops = LinearLimit(Reference.PlaneFace(rail, Vec3.ZERO, Vec3.X), Reference.Point(block, Vec3.ZERO), 5.0, 40.0)

    private fun assembly(): Assembly {
        val start =
            Assembly(mapOf(rail to Transform.IDENTITY, block to Transform.translation(Vec3(10.0, 10.0, 10.0))), setOf(rail), relations)
        return start.copy(placements = assertIs<Placement.Solved>(AssemblySolver().place(start)).placements, slides = listOf(stops))
    }

    @Test
    fun withinItsStopsTheBlockGoesWhereItIsDragged() {
        val placed = assertIs<Placement.Solved>(AssemblySolver().drag(assembly(), block, Vec3.ZERO, Vec3(25.0, 0.0, 0.0)))
        assertEquals(25.0, placed.placements.getValue(block).point(Vec3.ZERO).x, 1e-3)
    }

    @Test
    fun draggedPastAStopTheBlockStopsAtIt() {
        val placed = assertIs<Placement.Solved>(AssemblySolver().drag(assembly(), block, Vec3.ZERO, Vec3(90.0, 10.0, 10.0)))
        assertEquals(40.0, placed.placements.getValue(block).point(Vec3.ZERO).x, 1e-6)
        val back = assertIs<Placement.Solved>(AssemblySolver().drag(assembly(), block, Vec3.ZERO, Vec3(-50.0, 10.0, 10.0)))
        assertEquals(5.0, back.placements.getValue(block).point(Vec3.ZERO).x, 1e-6)
    }
}
