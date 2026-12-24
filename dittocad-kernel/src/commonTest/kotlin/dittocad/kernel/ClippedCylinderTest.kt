package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClippedCylinderTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val height = 1.25
    private val radius = 5.0
    private val reach = 6.0
    private val half = 3.0
    private val part = lever()

    private fun lever(): Body {
        val tab = box(reach, 2 * half, height, Vec3(0.0, -half, 0.0))
        val rails = tab.edges.filter { it.startVertex.position.x != it.endVertex.position.x }
        val rounded = Blends.fillet(tab, rails, 0.2, "rim").orThrow()
        return Booleans.union(cylinder(radius, height), rounded).orThrow()
    }

    @Test
    fun theCavityUsesTheTrueCylinderPlaneCrossingAtBothEndsOfTheArc() {
        val made = assertNotNull(DeMorganShell.hollow(part, wall, emptySet(), "shell", fit))
        val r = radius - wall
        val y = half - wall
        val x = sqrt((r - y) * (r + y))
        val inside = PI * r * r + 2 * y * (reach - wall) - y * x - r * r * asin(y / r)
        val volume = checkedProperties(part).volume - checkedProperties(made).volume
        assertNear(inside * (height - 2 * wall), volume)
        for (sign in listOf(-1.0, 1.0)) {
            val on = Vec3(x, sign * y, height / 2)
            assertEquals(Containment.BOUNDARY, made.locate(on, fit))
            assertEquals(Containment.INSIDE, made.locate(Vec3(3.85, sign * 2.7, height / 2), fit))
        }
    }

    @Test
    fun bothJoinsReadOnlyEdgesOfTheClippedCylinder() {
        val tubes = part.faces.filter { (it.surface as? Cylinder)?.radius == radius }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + others)
            val slabs = FaceSlabs(wall, fit)
            var seen = 0
            val joins = tubes.flatMap { tube ->
                slabs.cylinderJoins(tube) { edge ->
                    seen++
                    group.facesOn(edge).singleOrNull { it !== tube }
                }
            }
            assertEquals(2, joins.size)
            assertTrue(joins.all { checkedProperties(it).volume > 0.0 })
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
