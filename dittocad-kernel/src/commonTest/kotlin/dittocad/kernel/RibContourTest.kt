package dittocad.kernel

import dittocad.kernel.blend.RibRim
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesMeeting
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RibContourTest {
    private val height = 0.1
    private val radius = 0.5
    private val tip = 0.15
    private val length = 1.2
    private val inset = 0.2
    private val width = 0.6
    private val depth = 0.3
    private val tolerance = Tolerance.DEFAULT

    private fun blank(notch: Boolean = false): Body {
        val points = if (notch) {
            listOf(
                Vec2(0.0, 0.0),
                Vec2(width, 0.0),
                Vec2(width, tip),
                Vec2(inset, tip),
                Vec2(inset, length - tip),
                Vec2(width, length - tip),
                Vec2(width, length),
                Vec2(0.0, length),
            )
        } else {
            listOf(
                Vec2(0.0, 0.0),
                Vec2(width, 0.0),
                Vec2(width, tip),
                Vec2(width - inset, tip),
                Vec2(width - inset, length - tip),
                Vec2(width, length - tip),
                Vec2(width, length),
                Vec2(0.0, length),
                Vec2(0.0, length - tip),
                Vec2(inset, length - tip),
                Vec2(inset, tip),
                Vec2(0.0, tip),
            )
        }
        val rib = Solids.extrude(Profile.polygon(points), Frame.WORLD, height, "rib").orThrow()
        return Booleans.union(box(4.0, 4.0, 1.0, Vec3(-2.0, -2.0, -1.0), "base"), rib).orThrow()
    }

    private fun select(body: Body, at: Double): Edge =
        body.edges.single { it.midpoint.distanceTo(Vec3(0.0, at, height)) < tolerance.linear }

    private fun section(depth: Double): Double {
        val run = asin(depth / radius)
        return radius * depth - (depth * sqrt(radius * radius - depth * depth) + radius * radius * run) / 2.0
    }

    @Test
    fun bothTipsShareOneCylinderWhereTheCutReachesAcrossTheStem() {
        val rib = blank()
        val before = checkedProperties(rib).volume
        val removed = 2 * tip * section(depth) + (length - 2 * tip) * section(depth - inset)
        for (start in listOf(tip / 2.0, length - tip / 2.0)) {
            val edge = select(rib, start)
            val made = assertNotNull(RibRim(rib, edge, radius, tolerance).made("round"))
            assertNear(removed, before - checkedProperties(made).volume)
            val patch = made.faces.single { it.surface is Cylinder }
            assertNear(radius, (patch.surface as Cylinder).radius)
            assertEquals(8, patch.edges.size)
        }
    }

    @Test
    fun twoRailsSeparateTheTopIntoNamedPieces() {
        val rib = blank(notch = true)
        val before = checkedProperties(rib).volume
        val removed = length * section(depth) - (length - 2 * tip) * section(depth - inset)
        val picked = select(rib, length / 2.0)
        val made = assertNotNull(RibRim(rib, picked, radius, tolerance).made("round"))
        assertNear(removed, before - checkedProperties(made).volume)
        val patch = made.faces.single { it.surface is Cylinder }
        val rails = patch.edges.filter { edge -> edge.midpoint.z > height - tolerance.linear }
        assertEquals(2, rails.size)
        val caps = rails.map { edge -> made.facesOn(edge).single { it !== patch } }
        assertEquals(2, caps.map { it.name }.distinct().size)
        for ((rail, cap) in rails.zip(caps)) {
            assertNear(1.0, cap.normalAt(rail.midpoint) dot patch.normalAt(rail.midpoint))
        }
    }

    @Test
    fun unrelatedVolumesAddNoChecks() {
        val rib = blank()
        val edge = select(rib, tip / 2.0)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(rib.faces + others)
            var seen = 0
            val change = RibRim(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
