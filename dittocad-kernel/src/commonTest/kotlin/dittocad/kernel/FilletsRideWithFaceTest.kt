package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RiddenSweep
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The flat top of a bar moved with the fillet along its edge by the one volume they sweep: never parted from it by a step. */
class FilletsRideWithFaceTest {
    /** A bar [LONG] long, [HIGH] high and [WIDE] wide at its foot, its far side leaning in by [lean], [rounded] along that side's top. */
    private fun bar(lean: Double, rounded: Boolean = true): Body {
        val section = listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE - lean, HIGH), Vec2(0.0, HIGH))
        val sharp = Solids.extrude(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LONG, "bar").orThrow()
        val edge = sharp.edges.single { it.midpoint.distanceTo(Vec3(WIDE - lean, HIGH, LONG / 2)) < 1e-9 }
        return if (rounded) Blends.fillet(sharp, listOf(edge), RADIUS, "edge").orThrow() else sharp
    }

    private fun Body.top(): Face = faces.single { face -> face.edges.all { abs(it.midpoint.y - HIGH) < 1e-9 } }

    private fun Body.fillet(): Face = faces.single { it.surface is Cylinder }

    private fun moved(body: Body, by: Double): Body? = RiddenSweep(body, body.top(), Vec3.Y * by, Tolerance.DEFAULT).moved()

    /** Moved [by], the bar gains or loses the strip between its walls, and its fillet runs smoothly into the same two faces. */
    private fun rides(lean: Double, by: Double) {
        val body = bar(lean)
        val made = assertNotNull(moved(body, by))
        assertTrue(BodyCheck.findings(made).isEmpty())
        val width = WIDE - lean - lean * by / HIGH / 2
        assertEquals(width * by * LONG, made.properties.volume - body.properties.volume, 1e-6)
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        val round = made.fillet()
        assertEquals(body.fillet().name, round.name)
        assertEquals(RADIUS, (round.surface as Cylinder).radius, 1e-9)
        val smooth = round.edges.count { edge ->
            val beside = made.facesOn(edge).single { it !== round }
            round.normalAt(edge.midpoint).distanceTo(beside.normalAt(edge.midpoint)) < 1e-6
        }
        assertEquals(2, smooth, "edges the fillet runs smoothly over")
    }

    @Test
    fun aFilletOnAnUprightWallGoesWholeWithTheTop() = listOf(STEP, -STEP).forEach { rides(0.0, it) }

    @Test
    fun aFilletOnASlantedWallIsRolledAnewWhereTheTopGoes() = listOf(STEP, -STEP).forEach { rides(LEAN, it) }

    @Test
    fun aTopPushedToTheFootOrPastItIsLeftToTheOtherWays() =
        listOf(0.0, LEAN).forEach { lean -> listOf(-HIGH, -2 * HIGH).forEach { assertNull(moved(bar(lean), it)) } }

    @Test
    fun aTopWithNoFilletIsLeftToTheOtherWays() = assertNull(moved(bar(LEAN, rounded = false), STEP))

    private companion object {
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val LONG = 30.0
        const val LEAN = 4.0
        const val RADIUS = 1.0
        const val STEP = 0.5
    }
}
