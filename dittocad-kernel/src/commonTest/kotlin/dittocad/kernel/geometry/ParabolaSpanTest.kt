package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a parabola runs through a box: the span of its parameters there, from where it comes in to where it goes out. */
class ParabolaSpanTest {
    /**
     * An RC buggy's bevel gears: the parabola the gears' back cones meet in besides their line runs through the box of a
     * rim edge from 0.57 to 1.02. Where it comes in and goes out it lies on the box's sides, and each, rounded, lay
     * outside: only the middle between was held, and the edge's crossing was looked for along no length at all.
     */
    @Test
    fun theSpanRunsFromWhereItComesInToWhereItGoesOut() {
        val parabola = Parabola(
            Vec3(-3.7498074941006596, 12.148465029462646, -175.81221790056782),
            Vec3(-6.449807493701822, 16.501071002541053, -179.16172849363124),
            Vec3(-3.7498074941006525, 21.98434614313955, -179.47492763541885),
        )
        val box =
            Aabb(
                Vec3(-4.531521152373393, 19.411583258386855, -179.94120453752174),
                Vec3(-2.975765546746609, 20.297003555810353, -179.2723231535161),
            )
        val margin = box.size.length
        val (from, to) = assertNotNull(parabola.spanWithin(box, margin), "it runs through the box")
        assertEquals(0.5722845963, from, EXACT, "it comes in where it rises past the box's grown floor in y")
        assertEquals(1.0203476690, to, EXACT, "it goes out where it rises past the box's grown ceiling in y")
        (0..STEPS).map { from + (to - from) * it / STEPS }.forEach { t ->
            assertTrue(box.contains(parabola.point(t), margin * (1 + EXACT)), "all of the span is in the box: $t")
        }
    }

    @Test
    fun aParabolaPassingABoxByHasNoSpanThere() {
        val parabola = Parabola(Vec3(-1.0, 1.0, 0.0), Vec3(0.0, -1.0, 0.0), Vec3(1.0, 1.0, 0.0))
        assertNull(parabola.spanWithin(Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, -0.5, 1.0)), 0.0), "its vertex is at y = 0")
    }

    private companion object {
        const val EXACT = 1e-9
        const val STEPS = 16
    }

    /** A tube round a parabola bends without bound only near the tip, where the parabola turns tighter than the tube is wide. */
    @Test
    fun itBendsByWhatItDoesNearAPointNotByItsTip() {
        val parabola = Parabola(Vec3(-1.0, 1.0, 0.0), Vec3(0.0, -1.0, 0.0), Vec3(1.0, 1.0, 0.0))
        // y = x squared, which bends by 2 / (1 + 4 x squared) to the power 3/2.
        val bend = { x: Double -> 2.0 / (1.0 + 4.0 * x * x).pow(1.5) }
        assertEquals(bend(0.0), parabola.curvatureBound, 1e-12)
        val reach = 0.5
        val at = 3.0
        assertTrue(parabola.curvatureNear(Vec3(at, at * at, 0.0), reach) in bend(at)..bend(at - reach) + 1e-12)
        assertEquals(bend(0.0), parabola.curvatureNear(Vec3(0.25, 0.0, 0.0), reach), 1e-12)
    }
}
