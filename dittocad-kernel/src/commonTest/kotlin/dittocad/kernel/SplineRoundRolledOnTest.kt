package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.reversedU
import dittocad.kernel.geometry.rolledOnTo
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A round of radius 3 a file wrote as a cubic, 60 degrees of it, rolled on past a side to a face beyond. */
class SplineRoundRolledOnTest {
    private val turn = PI / 3

    private fun around(angle: Double, z: Double) = Vec3(3.0 * cos(angle), 3.0 * sin(angle), z)

    /** The arc from angle 0 to [turn] as one cubic, straight along z from 0 to 9. */
    private val round: BSplineSurface = run {
        val pull = 4.0 * tan(turn / 4)
        val net = listOf(0.0, 3.0, 6.0, 9.0).let { heights ->
            listOf(
                heights.map { around(0.0, it) },
                heights.map { around(0.0, it) + Vec3(0.0, pull, 0.0) },
                heights.map { around(turn, it) - Vec3(-sin(turn), cos(turn), 0.0) * pull },
                heights.map { around(turn, it) },
            )
        }
        val knots = List(4) { 0.0 } + List(4) { 1.0 }
        BSplineSurface(3, 3, knots, knots, net)
    }

    /** The flat face the round comes to 60 degrees past its end: across the way from the axis there. */
    private val beyond = Plane(Frame(Vec3.ZERO, Vec3(cos(2 * turn), sin(2 * turn), 0.0), Vec3.Z))

    private val side = listOf(around(turn, 0.0), around(turn, 9.0))

    @Test
    fun itKeepsItsRadiusPastTheFace() {
        listOf(round, round.reversedU(), round.transposed(), round.reversedU().transposed()).forEach { written ->
            val made = assertNotNull(written.rolledOnTo(side, beyond, Tolerance.DEFAULT))
            listOf(0.25, 0.75, 1.25, 1.75, 2.0).forEach { share ->
                val at = around(turn * share, 4.0)
                assertEquals(0.0, made.point(made.parameters(at)).distanceTo(at), 2e-3, "$share of the round's turn round")
            }
        }
    }

    @Test
    fun itIsUnchangedWhereItWas() {
        val made = assertNotNull(round.rolledOnTo(side, beyond, Tolerance.DEFAULT))
        listOf(0.0, 0.3, 0.7, 1.0).forEach { u ->
            assertEquals(0.0, made.point(Vec2(u, 0.4)).distanceTo(round.point(Vec2(u, 0.4))), 1e-12)
        }
    }

    @Test
    fun aFaceItNeverComesToLeavesItAlone() {
        assertNull(round.rolledOnTo(side, Plane(Frame(Vec3(0.0, 40.0, 0.0), Vec3.X, Vec3.Z)), Tolerance.DEFAULT))
    }
}
