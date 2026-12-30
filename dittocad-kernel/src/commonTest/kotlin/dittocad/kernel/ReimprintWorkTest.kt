package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ReimprintPoints
import dittocad.kernel.construct.ReimprintWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.reimprinted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val RADIUS = 15.0
private const val HIGH = 10.0
private const val NOTCH = 0.5
private const val LIFT = 0.5

/**
 * A ring's top carried up past notches round its rim, as a scale ring's wall beside its tick marks: how far the top
 * moved is measured once, and a corner is asked whether the move reaches it only for a face lying flush beside the top.
 * Every face beside the top was asked so at each corner, and each rim edge measured the move again: a Wabeco scale
 * ring's wall drag took ten times as long.
 */
class ReimprintWorkTest {
    @Test
    fun nearbyCornersKeepInsertionOrderAcrossTreeJoins() {
        val tol = Tolerance.DEFAULT.linear
        val first = Vertex(Vec3.X * tol)
        val nearer = Vertex(Vec3.ZERO)
        for (size in listOf(10, 1000)) {
            val points = ReimprintPoints(listOf(first, nearer), tol)
            val other = points.at(Vec3.Y)
            repeat(size) { points.at(Vec3.Z * (it + 1.0)) }
            val before = ReimprintWork.closePoints
            assertSame(first, points.at(Vec3.ZERO))
            assertSame(other, points.at(Vec3.Y))
            assertEquals(3L, ReimprintWork.closePoints - before)
            val local = Aabb(Vec3.ZERO, Vec3.ZERO)
            val stops = ReimprintWork.stopPoints
            assertEquals(listOf(first, nearer), points.along(local, null))
            assertEquals(listOf(first, nearer, other), points.along(local, Aabb(Vec3.ZERO, Vec3.Y)))
            assertEquals(5L, ReimprintWork.stopPoints - stops)
            assertEquals(listOf(first, nearer), points.atRim(local))
        }
    }

    private fun ring(notches: Int): Body = (0 until notches).fold(
        Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS, 0.0), Vec2(RADIUS, HIGH), Vec2(0.0, HIGH))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "ring",
        ).orThrow(),
    ) { body, index ->
        val turn = TWO_PI * index / notches
        val out = Vec3(cos(turn), sin(turn), 0.0)
        val across = Vec3(-sin(turn), cos(turn), 0.0)
        val corner = out * (RADIUS - NOTCH) - across * (NOTCH / 2) + Vec3(0.0, 0.0, HIGH - NOTCH)
        val notch = Solids.box(Vec3(2 * NOTCH, NOTCH, 2 * NOTCH), "notch$index", Frame(corner, out, across)).orThrow()
        Booleans.subtract(body, notch).orThrow()
    }

    private class Work(val faces: Int, val runs: Long, val measured: Long, val asked: Long)

    private fun work(notches: Int): Work {
        val body = ring(notches)
        val top = body.faces.single { it.surface is Plane && it.bounds.min.z > HIGH - Tolerance.DEFAULT.linear }
        val runs = ReimprintWork.runs
        val measured = ReimprintWork.measured
        val asked = ReimprintWork.reachedAsked
        reimprinted(body, top, Vec3(0.0, 0.0, LIFT), Tolerance.DEFAULT)
        return Work(body.faces.size, ReimprintWork.runs - runs, ReimprintWork.measured - measured, ReimprintWork.reachedAsked - asked)
    }

    @Test
    fun theMoveIsMeasuredOnceAndNoCornerBesideItAskedHowFarItReaches() {
        listOf(4, 16).map(::work).forEach { work ->
            assertTrue(work.measured <= work.runs * work.faces, "${work.measured} measures in ${work.runs} runs of ${work.faces} faces")
            assertEquals(0L, work.asked, "corners asked whether the move reaches them")
        }
    }
}
