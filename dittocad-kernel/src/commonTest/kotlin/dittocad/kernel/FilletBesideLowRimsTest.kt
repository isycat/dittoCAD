package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Wedge
import dittocad.kernel.blend.overWall
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class FilletBesideLowRimsTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun outsideRimsLeaveThreePatchesOfFloor() {
        val stock = box(1.0, 2.0, 1.0, Vec3(-1.0, 0.0, 0.0), "step")
        val cross = listOf(
            Vec2(-1.0, -1.0),
            Vec2(0.45, -1.0),
            Vec2(0.45, 0.0),
            Vec2(2.0, 0.0),
            Vec2(2.0, 2.0),
            Vec2(0.45, 2.0),
            Vec2(0.45, 3.0),
            Vec2(-1.0, 3.0),
        )
        val plane = Frame(-Vec3.Z, Vec3.X, Vec3.Y)
        val base = Solids.extrude(Profile.polygon(cross), plane, 1.0, "floor").orThrow()
        val model = Booleans.union(stock, base).orThrow()
        val after = checkRound(model)
        assertEquals(3, after.faces.count { it.name.value == "floor.top" })
    }

    @Test
    fun rimsBeyondBothEndsLeaveTheFilletTangentToTheFloor() {
        val stock = box(4.0, 6.0, 2.0, Vec3(-1.0, -2.0, -1.0), "stock")
        val cross = listOf(
            Vec2(0.0, 0.0),
            Vec2(0.45, 0.0),
            Vec2(0.45, -1.0),
            Vec2(1.0, -1.0),
            Vec2(1.0, 0.0),
            Vec2(2.0, 0.0),
            Vec2(2.0, 2.0),
            Vec2(1.0, 2.0),
            Vec2(1.0, 3.0),
            Vec2(0.45, 3.0),
            Vec2(0.45, 2.0),
            Vec2(0.0, 2.0),
        )
        val tool = Solids.extrude(Profile.polygon(cross), Frame.WORLD, 2.0, "pocket").orThrow()
        checkRound(Booleans.subtract(stock, tool).orThrow())
    }

    private fun checkRound(model: Body): Body {
        val picked = model.edges.single { it.midpoint.distanceTo(Vec3.Y) <= fit.linear }
        val after = Blends.fillet(model, listOf(picked), 0.5, "fillet").orThrow()
        val patch = after.faces.single { it.surface is Cylinder }
        val rails = patch.edges.filter { it.curve is Line }
        assertEquals(2, rails.size)
        rails.forEach { edge ->
            val wall = after.facesOn(edge).single { it !== patch }
            assertNear(wall.normalAt(edge.midpoint), patch.normalAt(edge.midpoint))
        }
        assertNear(model.properties.volume + 0.5 * (1 - PI / 4), checkedProperties(after).volume)
        return after
    }

    @Test
    fun onlyTheRimAcrossTheFootIsRead() {
        listOf(10, 1000).forEach { count ->
            val teeth = (1..count).flatMap {
                val y = 2.0 * it
                listOf(Vec2(3.0, y), Vec2(3.0, y + 1), Vec2(4.0, y + 1), Vec2(4.0, y + 2))
            }
            val outline = listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 2.0)) + teeth +
                listOf(Vec2(-1.0, 2.0 * count + 2), Vec2(-1.0, 2.0), Vec2(0.0, 2.0))
            val block = Solids.extrude(Profile.polygon(outline), Frame.WORLD, 1.0, "base").orThrow()
            val foot = block.edges.single { it.midpoint.distanceTo(Vec3.Y + Vec3.Z) <= fit.linear }
            val floor = block.facesOn(foot).single { it.normalAt(foot.midpoint).z > 0.0 }
            val step = box(1.0, 2.0, 8.0, Vec3(-1.0, 0.0, 1.0), "step")
            val wall = step.faces.single { it.normalAt(foot.midpoint).x > 0.0 }
            val start = foot.startVertex.position
            val contacts = start + Vec3.X * 5.0 to start + Vec3.Z * 5.0
            val wedge = Wedge(foot, floor, wall, contacts, 5.0, start + (Vec3.X + Vec3.Z) * 5.0, concave = true)
            var reads = 0
            val users = object : Map<Edge, List<Pair<Coedge, Face>>> by emptyMap() {
                override fun get(key: Edge): List<Pair<Coedge, Face>> {
                    reads++
                    return (block.usesOf[key] ?: step.usesOf.getValue(key)).map { (face, use) -> use to face }
                }
            }
            val rolled = assertNotNull(overWall(wedge, users, fit))
            assertNear(start + Vec3.X * 4.0, rolled.onFirst)
            assertNear(start + Vec3.Z * sqrt(24.0), rolled.onSecond)
            assertEquals(1, reads)
        }
    }
}
