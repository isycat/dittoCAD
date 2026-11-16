package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 5.05
private const val HOLE = 30.0
private const val POINT = 3.03
private const val SIDE = 40.0

/**
 * A block drilled blind, its hole ending in a drill's point: a cone whose one face holds its apex, with no edge there.
 * The apex has no angle round the axis of its own and lies on no face as the face is located, so the cone's face was
 * boxed from its rim alone, and a ray from below the point passed through it uncounted: every point under the hole was
 * found outside the block, and the intersection of a NIST part with itself was found inside out (report 405).
 */
class DrilledBlindHoleTest {
    private val drilled: Body = run {
        val drill = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, -POINT), Vec2(RADIUS, 0.0), Vec2(RADIUS, HOLE), Vec2(0.0, HOLE))),
            Frame(Vec3(0.0, 0.0, -HOLE), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "drill",
        ).orThrow()
        val block = Solids.box(Vec3(SIDE, SIDE, SIDE), "block", Frame(Vec3(-SIDE / 2, -SIDE / 2, -SIDE), Vec3.X, Vec3.Y)).orThrow()
        Booleans.subtract(block, drill).orThrow()
    }

    @Test
    fun theDrilledBlockIsSoundAndHoldsWhatIsLeft() {
        assertEquals(emptyList(), BodyCheck.findings(drilled).map { it.message })
        val hole = PI * RADIUS * RADIUS * (HOLE + POINT / 3)
        val volume = drilled.properties.volume
        assertTrue(abs(volume - (SIDE * SIDE * SIDE - hole)) <= 1e-9 * volume, "the block holds $volume")
    }

    @Test
    fun everyPointAroundTheDrillsPointIsFoundOnItsSide() {
        val wrong = (-30..30).flatMap { i -> (-50..10).map { k -> Vec3(i * 0.2 + 0.013, 0.0071, -HOLE - POINT + k * 0.1 + 0.0037) } }
            .mapNotNull { p ->
                val across = sqrt(p.x * p.x + p.y * p.y)
                val inHole = if (p.z >= -HOLE) across < RADIUS else across < (p.z + HOLE + POINT) * RADIUS / POINT
                val got = drilled.locate(p, Tolerance.DEFAULT)
                val wanted = if (inHole) Containment.OUTSIDE else Containment.INSIDE
                "$p: $got".takeIf { got != Containment.BOUNDARY && got != wanted }
            }
        assertEquals(emptyList(), wrong.take(5), "${wrong.size} points found on the wrong side")
    }
}
