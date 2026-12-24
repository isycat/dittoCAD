package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An arm on a round hub, its flat top moved until it lies level with the hub's: the fillet between them closes, and no step is left. */
class ArmRunAnewTest {
    /** The hub, its axis along y between [hub]'s ends, with the arm [WIDE] either side of the middle, its top [high]. */
    private fun sharp(high: Double, hub: Double): Body {
        val round = Solids.cylinder(HUB, 2 * hub, "hub", Frame.fromZ(Vec3(0.0, -hub, 0.0), Vec3.Y)).orThrow()
        val side = listOf(Vec2(-LONG, -LOW), Vec2(0.0, -LOW), Vec2(0.0, high), Vec2(-LONG, high))
        val arm = Solids.extrude(Profile.polygon(side), Frame(Vec3(0.0, WIDE, 0.0), Vec3.X, Vec3.Z), 2 * WIDE, "arm").orThrow()
        return Booleans.union(round, arm).orThrow()
    }

    private fun Edge.spread(): List<Vec3> = SHARES.map { curve.point(start + (end - start) * it) }

    private fun Body.top(high: Double): Face =
        faces.single { face -> face.surface is Plane && face.edges.all { edge -> edge.spread().all { abs(it.z - high) < NEAR } } }

    private fun Body.nearest(p: Vec3): Edge = edges.minBy { edge -> edge.spread().minOf { it.distanceTo(p) } }

    /** The arm's rims rounded, and then the corner all round the hub. */
    private fun rounded(high: Double): Body {
        val whole = sharp(high, 3 * WIDE)
        val rims = listOf(-WIDE, WIDE).map { whole.nearest(Vec3(-LONG / 2, it, high)) }
        val rimmed = Blends.fillet(whole, rims, RIM, "rim").orThrow()
        val corners = listOf(-WIDE, WIDE).map { rimmed.nearest(Vec3(-sqrt(HUB * HUB - 1.0), it, 1.0)) }
        return Blends.fillet(rimmed, corners.distinct(), COVE, "cove", chain = true).orThrow()
    }

    /** The arm's section from the hub's middle height up to its top [high], with the fillet's between the top and the hub. */
    private fun section(high: Double): Double {
        val meets = sqrt(HUB * HUB - high * high)
        val hub = (high * meets + HUB * HUB * asin(high / HUB)) / 2
        val reach = HUB + COVE
        val centre = sqrt(maxOf(0.0, reach * reach - (high + COVE) * (high + COVE)))
        val corners = listOf(Vec2(0.0, 0.0), Vec2(meets, high), Vec2(centre, high), Vec2(centre, high + COVE))
        val around = (corners + corners.first()).zipWithNext().sumOf { (a, b) -> a.x * b.y - b.x * a.y } / 2
        val ball = COVE * COVE * acos(minOf(1.0, (high + COVE) / reach)) / 2
        val sector = HUB * HUB * (asin(meets / HUB) - asin(centre / reach)) / 2
        return LONG * high - hub + abs(around) - ball - sector
    }

    @Test
    fun theFilletClosesWhereTheTopLandsLevelWithTheHub() {
        val whole = sharp(HIGH, WIDE)
        val foot = whole.nearest(Vec3(-sqrt(HUB * HUB - HIGH * HIGH), 0.0, HIGH))
        val body = Blends.fillet(whole, listOf(foot), COVE, "cove").orThrow()
        val top = body.top(HIGH)
        val by = HUB - HIGH
        listOf(Shells.shiftFace(body, top.name, Vec3.Z * by), Shells.moveFace(body, top.name, by)).forEach { moved ->
            val made = moved.orThrow()
            val change = checkedProperties(made).volume - checkedProperties(body).volume
            assertEquals(2 * WIDE * (section(HUB) - section(HIGH)), change, 1e-6)
            assertEquals(body.faces.size - 1, made.faces.size, "the fillet alone is gone")
            assertEquals(top.name, made.top(HUB).name)
        }
    }

    @Test
    fun theFilletsOfTheRimAndRoundTheHubAreRolledAnew() {
        val body = rounded(HIGH)
        val made = Shells.shiftFace(body, body.top(HIGH).name, Vec3.Z * (HUB - HIGH)).orThrow()
        assertEquals(checkedProperties(rounded(HUB)).volume, checkedProperties(made).volume, 1e-6)
        assertTrue(made.faces.all { it.name in body.faces.map(Face::name) }, "every face keeps its name")
        assertEquals(rounded(HUB).faces.size, made.faces.size)
    }

    /**
     * A slot across the arm close under its fillets parts it, or takes the end
     * it would be run on from: its top is moved another way, as on any other part.
     */
    @Test
    fun anArmASlotPartsIsNotRunOn() {
        listOf(-LONG / 2 - WIDE, -HUB - RIM).forEach { end ->
            val across = listOf(Vec2(-LONG + WIDE, UNDER), Vec2(end, UNDER), Vec2(end, UNDER + RIM), Vec2(-LONG + WIDE, UNDER + RIM))
            val slot = Solids.extrude(Profile.polygon(across), Frame(Vec3(0.0, 2 * WIDE, 0.0), Vec3.X, Vec3.Z), 4 * WIDE, "slot").orThrow()
            val body = Booleans.subtract(rounded(HIGH), slot).orThrow()
            val made = Shells.shiftFace(body, body.top(HIGH).name, Vec3.Z * (HUB - HIGH)).orThrow()
            assertTrue(checkedProperties(made).volume > checkedProperties(body).volume)
            assertEquals(body.top(HIGH).name, made.top(HUB).name)
        }
    }

    private companion object {
        const val HUB = 4.0
        const val HIGH = 3.5
        const val WIDE = 1.0
        const val LONG = 12.0
        const val LOW = 2.0
        const val RIM = 0.3
        const val COVE = 0.5
        const val UNDER = 2.8
        const val NEAR = 1e-9
        val SHARES = (0..64).map { it / 64.0 }
    }
}
