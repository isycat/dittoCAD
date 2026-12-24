package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.endToEndRun
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * One fillet's pieces end to end are what a delete of one of them takes. Round the rim of a notch whose corner is
 * rounded they are the two straight fillets and the piece of a torus between them, picked at any of the three; the
 * rounded corner they ride over is of another radius and is a side of the torus, so it is no piece of theirs. At a
 * block's corner with a ball each of the three fillets is a run of its own, the ball and the other two no part of it.
 */
class RoundEndToEndRunTest {
    private val block: Body = box(SIDE, SIDE, HEIGHT, Vec3(0.0, 0.0, 0.0), "b")

    private val notched: Body = Booleans.subtract(block, box(NOTCH, NOTCH, HEIGHT, Vec3(NOTCH, NOTCH, 0.0), "n")).orThrow()

    private val upright: List<Edge> = notched.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.x - NOTCH) < NEAR && abs(it.y - NOTCH) < NEAR }
    }

    private val walled: Body = Blends.fillet(notched, upright, WALL, "w").orThrow()

    /** Whether [point] lies on the top along one of the notch's two walls. */
    private fun onRim(point: Vec3): Boolean {
        val alongOne = abs(point.x - NOTCH) < NEAR && point.y > NOTCH
        val alongOther = abs(point.y - NOTCH) < NEAR && point.x > NOTCH
        return abs(point.z - HEIGHT) < NEAR && (alongOne || alongOther)
    }

    private val rim: List<Edge> = walled.edges.filter { onRim(it.startVertex.position) && onRim(it.endVertex.position) }

    private val rimmed: Body = Blends.fillet(walled, rim, RADIUS, "f").orThrow()

    private val corner: List<Edge> = block.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).any { (it - Vec3(SIDE, SIDE, HEIGHT)).length < NEAR }
    }

    private val balled: Body = Blends.fillet(block, corner, RADIUS, "f").orThrow()

    @Test
    fun aRimsFilletsAndTheTorusBetweenThemAreOneRunPickedAtAnyOfThem() {
        val pieces = rimmed.faces.filter { it.name.value.startsWith("f") }.mapTo(LinkedHashSet()) { it.name }
        assertEquals(rim.size, pieces.size)
        pieces.forEach { assertEquals(pieces, Rounds.endToEndRun(rimmed, it), it.value) }
    }

    @Test
    fun aDeleteOfOnePieceTakesTheRunAndLeavesTheCornerItRodeOver() {
        val picked = rimmed.faces.first { it.name.value.startsWith("f") && it.surface is Cylinder }.name
        val left = Heals.deleteFaces(rimmed, setOf(picked), alone = Rounds.endToEndRun(rimmed, picked)).orThrow()
        assertEquals(checkedProperties(walled).volume, checkedProperties(left).volume, EXACT)
        assertEquals(walled.faces.size, left.faces.size)
    }

    @Test
    fun aRunThatDoesNotComeOffAloneLeavesTheDeleteAsItIsWithoutOne() {
        val picked = setOf(rimmed.faces.first { it.name.value.startsWith("f") && it.surface is Cylinder }.name)
        val top = rimmed.faces.single { face -> face.edges.all { abs(it.midpoint.z - HEIGHT) < NEAR } }.name
        val without = Heals.deleteFaces(rimmed, picked).orThrow()
        val left = Heals.deleteFaces(rimmed, picked, alone = picked + top).orThrow()
        assertEquals(checkedProperties(without).volume, checkedProperties(left).volume, EXACT)
        assertEquals(without.faces.map { it.name }, left.faces.map { it.name })
    }

    @Test
    fun eachFilletAtABallIsARunOfItsOwn() {
        val fillets = balled.faces.filter { it.name.value.startsWith("f") && it.surface is Cylinder }
        assertEquals(corner.size, fillets.size)
        fillets.forEach { assertEquals(setOf(it.name), Rounds.endToEndRun(balled, it.name), it.name.value) }
    }

    private companion object {
        const val SIDE = 20.0
        const val HEIGHT = 5.0
        const val NOTCH = 10.0
        const val WALL = 2.0
        const val RADIUS = 1.0
        const val NEAR = 1e-9
        const val EXACT = 1e-9
    }
}
