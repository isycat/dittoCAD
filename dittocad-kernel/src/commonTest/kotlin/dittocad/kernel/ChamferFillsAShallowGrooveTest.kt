package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.orHollowBevelled
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A chamfer at the round end of a long island in a groove narrower and shallower than the chamfer. */
class ChamferFillsAShallowGrooveTest {
    private val tip = Segment.ArcTo(Vec2(0.0, ISLAND), Vec2(0.0, 0.0), counterclockwise = true)

    @Test
    fun theBevelGoesOnRoundUntilTheGroovesFarSideTakesItIn() = filled(tip, 1e-6)

    @Test
    fun aFilesSplineIsFollowedAsTheArcItStandsFor() {
        val arc = hermitesThrough(
            listOf({ t: Double -> Vec3(cos(t), sin(t), 0.0) * ISLAND } to { t: Double -> Vec3(-sin(t), cos(t), 0.0) * ISLAND }),
            -PI / 2,
            PI / 2,
            LOOSE,
        ).single()
        filled(Segment.CurveTo(tip.end, arc), LOOSE)
    }

    @Test
    fun noHollowIsClosedOffWhereTheWedgesEndsMeetBeforeItGoesOn() {
        val plate = Solids.box(Vec3(8.0, 4.0, THICK), "plate", Frame(Vec3(-4.0, -2.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val half = hermitesThrough(
            listOf({ t: Double -> Vec3(2 * cos(t), sin(t), 0.0) } to { t: Double -> Vec3(-2 * sin(t), cos(t), 0.0) }),
            0.0,
            PI,
            LOOSE,
        ).single()
        val oval = ProfileLoop.Path(Vec2(2.0, 0.0), listOf(Segment.CurveTo(Vec2(-2.0, 0.0), half), Segment.LineTo(Vec2(2.0, 0.0))))
        val boss = Solids.extrude(Profile(oval), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2 * THICK, "boss").orThrow()
        val body = Booleans.union(plate, boss).orThrow()
        val foot = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, 1.0, THICK)) < LOOSE }
        val refused = outcomeOf<Body> { fail(FailureKind.INVALID_RESULT, "refused") }
        val before = BlendWork.hollows
        assertIs<Outcome.Failed>(refused.orHollowBevelled(body, listOf(foot), Section.Flat(SIZE, SIZE), "c", Tolerance.DEFAULT))
        assertEquals(before, BlendWork.hollows)
    }

    /** Checks that the chamfer round an island's [end] fills the groove by as much as worked out, [within] that. */
    private fun filled(end: Segment, within: Double) {
        val body = grooved(end)
        val floor = body.faces.single { it.name.value.startsWith("groove") && it.bounds.maxZ < THICK - DEEP / 2 }
        val foot = floor.edges.single { edge -> edge.midpoint.let { it.x > 0.0 && sqrt(it.x * it.x + it.y * it.y) < ISLAND + WIDTH / 2 } }
        val made = Blends.chamfer(body, listOf(foot), SIZE, "c").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message })
        assertEquals(1, made.shells.size)
        assertTrue(made.creasesSince(body).isEmpty(), made.creasesSince(body).toString())
        val walls = made.faces.map { it.name.value }.filter { name -> WALLS.any { name.startsWith("c.chamfer.$it") } }
        assertEquals(emptyList(), walls)
        assertEquals(expected(), made.properties.volume - body.properties.volume, within)
    }

    private fun grooved(end: Segment): Body {
        val plate = Solids.box(Vec3(8.0, 4.0, THICK), "plate", Frame(Vec3(-6.0, -2.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val ring = Profile(around(ISLAND + WIDTH), listOf(around(ISLAND, end)))
        val groove = Solids.extrude(ring, Frame(Vec3.Z * (THICK - DEEP), Vec3.X, Vec3.Y), 1.0, "groove").orThrow()
        return Booleans.subtract(plate, groove).orThrow()
    }

    /** What lies [out] of the line from the origin to [LONG] back from it, its end at the origin drawn by [end]. */
    private fun around(out: Double, end: Segment = Segment.ArcTo(Vec2(0.0, out), Vec2(0.0, 0.0), counterclockwise = true)): ProfileLoop {
        val far = Vec2(-LONG, 0.0)
        val back = Segment.ArcTo(Vec2(-LONG, -out), far, counterclockwise = true)
        return ProfileLoop.Path(Vec2(0.0, -out), listOf(end, Segment.LineTo(Vec2(-LONG, out)), back, Segment.LineTo(Vec2(0.0, -out))))
    }

    /** The half ring round the island's end, filled to the top, and on either side as far as the cone reaches at each height. */
    private fun expected(): Double {
        val across = ISLAND + WIDTH
        val steps = 1000
        val sides = (0 until steps).sumOf { step ->
            val reach = ISLAND + SIZE - DEEP * (step + 0.5) / steps
            val under = { y: Double -> (y * sqrt(reach * reach - y * y) + reach * reach * asin(y / reach)) / 2 }
            2 * (under(across) - under(ISLAND)) * DEEP / steps
        }
        return PI / 2 * (across * across - ISLAND * ISLAND) * DEEP + sides
    }

    private companion object {
        const val SIZE = 0.5
        const val ISLAND = 0.37
        const val WIDTH = 0.29
        const val DEEP = 0.1
        const val THICK = 1.0
        const val LONG = 3.0

        /** How far off its arc a file's spline lies. */
        const val LOOSE = 2e-3

        /** The faces of a wedge other than its bevel. */
        val WALLS = listOf("low", "high", "side1", "side2")
    }
}
