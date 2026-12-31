package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals

class OneSideRoundTest {
    private fun pulled(shaft: Body, edge: Edge): Body {
        fun rounded(radius: Double) = Blends.fillet(shaft, listOf(edge), radius, "round").orThrow()
        val body = rounded(2.0)
        val round = Rounds.of(body).single()
        val moved = Shells.moveFace(body, round.face, 0.2).orThrow()
        val radius = round.radiusMovedBy(0.2)
        assertEquals(listOf(round.face), Rounds.of(moved).map { it.face })
        assertNear(radius, Rounds.of(moved).single().radius)
        assertNear(checkedProperties(rounded(radius)).volume, checkedProperties(moved).volume)
        return moved
    }

    @Test
    fun pullingOneRoundAlongAFlatLeavesTheOtherEdgeSharp() {
        val cutter = box(30.0, 40.0, 40.0, Vec3(7.0, -20.0, -10.0))
        val shaft = Booleans.subtract(cylinder(12.0, 20.0), cutter).orThrow()
        fun uprights(body: Body) = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val edges = uprights(shaft)
        val moved = pulled(shaft, edges.single { it.midpoint.y > 0.0 })
        assertNear(edges.single { it.midpoint.y < 0.0 }.midpoint, uprights(moved).single { it.midpoint.y < 0.0 }.midpoint)
    }

    @Test
    fun pullingTheEndRoundLeavesBothShoulderEdgesSharp() {
        val base = cylinder(8.0, 20.0, name = "base")
        val shaft = Booleans.union(base, cylinder(5.0, 40.0)).orThrow()
        val moved = pulled(shaft, shaft.edges.single { it.curve is Circle && it.midpoint.z == 40.0 })
        val shoulder = moved.edges.filter { it.midpoint.z == 20.0 }
        assertEquals(listOf(5.0, 8.0), shoulder.map { (it.curve as Circle).radius }.sorted())
    }
}
