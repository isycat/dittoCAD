package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WidenedBoss
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A round boss's tapered side pulled out widens the boss: its flat top runs on to the new side and what it stands on is
 * met wherever the wider side reaches it, as a tyre's tread studs dragged out (refused: "moved this far its faces would
 * meet differently ... the edge between ... would cross the edge between ...").
 */
class BossWidenedTest {
    private val foot = 3.0
    private val top = 2.5
    private val tall = 3.0

    /** A frustum [foot] wide at its foot and [top] at its top, [tall] high, standing on [ground] at height [at]. */
    private fun bossOn(ground: Body, at: Double, sunk: Double = 0.0): Body {
        val slope = (top - foot) / tall
        val outline = listOf(
            Vec2(0.0, at - sunk),
            Vec2(foot - slope * sunk, at - sunk),
            Vec2(top, at + tall),
            Vec2(0.0, at + tall),
        )
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val boss = Solids.revolve(Profile.polygon(outline), upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "boss").orThrow()
        return Booleans.union(ground, boss).orThrow()
    }

    private fun frustum(low: Double, high: Double, height: Double): Double = PI * height / 3.0 * (low * low + low * high + high * high)

    @Test
    fun aBossOnAFlatBlockWidensByTheFrustumBetweenItsSides() {
        val body = bossOn(box(20.0, 20.0, 5.0, Vec3(-10.0, -10.0, 0.0)), 5.0)
        val side = body.faces.single { it.surface is Cone }
        val distance = 0.5
        val moved = assertNotNull(WidenedBoss.moved(body, side.name, distance, Tolerance.DEFAULT), "the boss widens")
        // Along its normal the side moves out the further across, the steeper it leans.
        val wider = distance * sqrt(1.0 + ((top - foot) / tall).let { it * it })
        val added = frustum(foot + wider, top + wider, tall) - frustum(foot, top, tall)
        assertNear(checkedProperties(body).volume + added, checkedProperties(moved).volume, 1e-7, "the block and the wider boss")
        assertTrue(moved.faces.count { it.surface is Cone } == 1, "one side, wider")
    }

    @Test
    fun aBossOnARoundBaseMeetsItWhereverTheWiderSideReachesIt() {
        val ground = cylinder(30.0, 20.0, Frame(Vec3(-10.0, 0.0, -25.0), Vec3.Y, Vec3.Z), "ground")
        val body = bossOn(ground, 5.0, sunk = 0.5)
        val side = body.faces.single { it.surface is Cone }
        val moved = assertNotNull(WidenedBoss.moved(body, side.name, 0.5, Tolerance.DEFAULT), "the boss widens on the round base")
        val volume = checkedProperties(moved).volume
        assertTrue(volume > checkedProperties(body).volume, "it only adds")
    }

    @Test
    fun aPushOrAFaceOfAnotherKindIsLeftToOtherWays() {
        val body = bossOn(box(20.0, 20.0, 5.0, Vec3(-10.0, -10.0, 0.0)), 5.0)
        val side = body.faces.single { it.surface is Cone }
        assertNull(WidenedBoss.moved(body, side.name, -0.5, Tolerance.DEFAULT), "a push")
        val flat = body.faces.first { it.surface !is Cone }
        assertNull(WidenedBoss.moved(body, flat.name, 0.5, Tolerance.DEFAULT), "a flat face")
    }
}
