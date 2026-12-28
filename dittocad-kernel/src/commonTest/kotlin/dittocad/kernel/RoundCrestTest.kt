package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BetweenBalls
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoundCrestTest {
    private val radius = 0.3
    private val major = 25.0
    private val height = 8.0
    private val y = -3.0
    private val file = Tolerance(0.005)

    private fun rounded(): Body {
        val blank = cylinder(major + radius, height, Frame(Vec3.ZERO, -Vec3.X, -Vec3.Y), "base")
        val side = box(30.0, 5.0, 10.0, Vec3(-2.0, -8.0, -1.0), "side")
        val cut = Booleans.intersect(blank, side).orThrow()
        val rim = cut.edges.filter { edge ->
            val p = edge.midpoint
            val upright = (p.y == y && p.x > 0) || (p.y == -8.0 && p.x < 0)
            p.z == height || (p.z == height / 2 && upright)
        }
        return Blends.fillet(cut, rim, radius, "roll").orThrow()
    }

    private fun checkCrest(body: Body) {
        val top = body.faces.single { abs(it.bounds.min.z - height) < file.linear }
        val crest = top.edges.single { abs(((it.curve as? Circle)?.radius ?: 0.0) - radius) < file.linear }
        val ends = listOf(crest.startVertex.position, crest.endVertex.position).sortedBy { it.y }
        val x = sqrt(major * major - (y - radius) * (y - radius))
        assertNear(Vec3(x, y, height), ends.last())
        assertNear(major, (ends.first() - Vec3.Z * height).length)
        assertTrue(ends.first().x > x)
    }

    @Test
    fun theCrestStopsAtTheFirstContactWithTheRing() {
        val stock = rounded()
        val pick = stock.faces.single {
            it.surface is Cylinder && it.bounds.min.z > 0.0 && abs(it.bounds.min.y - y + radius) < file.linear
        }
        val counts = listOf(0, 10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val body = Body(stock.faces + others)
            var seen = 0
            val removal = BetweenBalls(body, file) {
                seen++
                body.facesOn(it)
            }
            val made = assertNotNull(removal.remove(pick.name))
            checkCrest(made)
            if (count == 0) assertTrue(checkedProperties(made).volume > stock.properties.volume)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(1, counts.distinct().size)
    }
}
