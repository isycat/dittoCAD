package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuledBendRowsTest {
    private val slant = PI / 12
    private val top = Plane(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y))
    private val wall = Cylinder(Frame.WORLD, 6.0)
    private val rim = Ellipse(top.frame, wall.radius / cos(slant), wall.radius)
    private val reach = 0.001

    private fun bevel() = Ruled(NormalFoot(rim, top, 1.5, 1.0), NormalFoot(rim, wall, 1.5, -1.0))

    @Test
    fun aQueryAcrossTheSeamNeedsNoGridRows() {
        val face = bevel()
        val point = face.point(Vec2(0.0, 0.5))
        val before = RuledWork.bendRows
        val bend = face.bendBound(point, reach)
        assertTrue(bend.isFinite() && bend > 0.0)
        assertEquals(0L, RuledWork.bendRows - before)
    }

    @Test
    fun aStripReadsTheSameRowsForTenAndAThousandProbes() {
        val full = bevel()
        val middle = Vec2(PI, 0.5)
        val before = RuledWork.bendRows
        full.bendBound(full.point(middle), full.derivatives(middle).first.length * (PI - reach))
        val all = RuledWork.bendRows - before

        fun rows(count: Int): Long {
            val face = bevel()
            val start = RuledWork.bendRows
            repeat(count) { i ->
                val point = face.point(Vec2(PI / 2, 0.25 + 0.5 * i / count))
                assertEquals(full.bendBound(point, reach), face.bendBound(point, reach))
            }
            return RuledWork.bendRows - start
        }

        val small = rows(10)
        assertTrue(small in 1L until all)
        assertEquals(small, rows(1_000))
    }
}
