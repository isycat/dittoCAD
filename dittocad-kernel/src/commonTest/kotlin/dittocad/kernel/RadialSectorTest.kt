package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A round between two faces it runs on smoothly into, offset by itself: it steps off those, and the faces at its ends run on to meet it. */
class RadialSectorTest {
    private fun extruded(section: List<Vec2>, from: Vec3, high: Double, name: String): Body =
        Solids.extrude(Profile.polygon(section), Frame(from, Vec3.X, Vec3.Y), high, name).orThrow()

    private fun offset(body: Body, at: Vec3, by: Double): Body {
        val round = body.faces.filter { it.surface is Cylinder }.minBy { (it.surface as Cylinder).frame.origin.distanceTo(at) }
        val made = FaceOffsets.offset(body, round.name, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        return made
    }

    /** Each end wall of a pocket turns a corner within its foot's round: the round raised off wall and floor ends on both its faces. */
    @Test
    fun aRoundRaisedInAPocketEndsOnItsBrokenWalls() {
        val block =
            extruded(listOf(Vec2(-5.0, -10.0), Vec2(10.0, -10.0), Vec2(10.0, 20.0), Vec2(-5.0, 20.0)), Vec3(0.0, 0.0, -5.0), 10.0, "block")
        val hollow = extruded(
            listOf(Vec2(0.0, 0.0), Vec2(1.0, -1.0), Vec2(6.0, -3.0), Vec2(6.0, LONG + 3.0), Vec2(1.0, LONG + 1.0), Vec2(0.0, LONG)),
            Vec3.ZERO,
            10.0,
            "hollow",
        )
        val long = extruded(listOf(Vec2(0.0, -8.0), Vec2(8.0, -8.0), Vec2(8.0, 18.0), Vec2(0.0, 18.0)), Vec3.ZERO, 10.0, "long")
        val foot = long.edges.single { it.midpoint.distanceTo(Vec3(0.0, LONG / 2, 0.0)) < 1e-9 }
        val rounded = Blends.fillet(long, listOf(foot), RADIUS, "foot").orThrow()
        val body = Booleans.subtract(block, Booleans.intersect(rounded, hollow).orThrow()).orThrow()
        val made = offset(body, Vec3(RADIUS, 0.0, RADIUS), RAISED)
        assertEquals(body.faces.size + 2, made.faces.size)
        val along = Frame(Vec3(RADIUS, 20.0, RADIUS), Vec3.X, Vec3.Z)
        val (outer, inner) = listOf(RADIUS, RADIUS - RAISED).map { Solids.extrude(Profile.circle(it), along, 40.0, "ring$it").orThrow() }
        val quarter =
            extruded(listOf(Vec2(0.0, -20.0), Vec2(RADIUS, -20.0), Vec2(RADIUS, 20.0), Vec2(0.0, 20.0)), Vec3.ZERO, RADIUS, "quarter")
        val added = listOf(quarter, hollow).fold(Booleans.subtract(outer, inner).orThrow()) { left, by ->
            Booleans.intersect(left, by).orThrow()
        }
        assertTrue(added.properties.volume > 0.0)
        assertEquals(added.properties.volume, made.properties.volume - body.properties.volume, 1e-6)
    }

    /** One of the two rounds at a thin prong's root grows through it: the prong is cut loose and goes. */
    @Test
    fun aRoundGrownThroughAProngTakesTheProngOff() {
        val half = 0.15
        val outline = listOf(
            Vec2(-5.0, -5.0),
            Vec2(5.0, -5.0),
            Vec2(5.0, 0.0),
            Vec2(half, 0.0),
            Vec2(half, 1.0),
            Vec2(-half, 1.0),
            Vec2(-half, 0.0),
            Vec2(-5.0, 0.0),
        )
        val sharp = extruded(outline, Vec3.ZERO, THICK, "clip")
        val roots = sharp.edges.filter { edge -> listOf(half, -half).any { edge.midpoint.distanceTo(Vec3(it, 0.0, THICK / 2)) < 1e-9 } }
        val body = Blends.fillet(sharp, roots, ROOT, "root").orThrow()
        val made = offset(body, Vec3(half + ROOT, ROOT, 0.0), -RAISED)
        assertEquals(1, made.shells.size)
        // The three faces of the prong go; the round and its step come.
        assertEquals(sharp.faces.size - 3 + 2, made.faces.size)
        // What is left is the bar less the quarter round below its top.
        val radius = ROOT + RAISED
        val under = { h: Double -> (h * sqrt(radius * radius - h * h) + radius * radius * asin(h / radius)) / 2 }
        assertEquals((50.0 - (under(radius) - under(ROOT))) * THICK, made.properties.volume, 1e-6)
    }

    private companion object {
        const val LONG = 10.0
        const val RADIUS = 2.0
        const val RAISED = 0.5
        const val ROOT = 0.12
        const val THICK = 0.42
    }
}
