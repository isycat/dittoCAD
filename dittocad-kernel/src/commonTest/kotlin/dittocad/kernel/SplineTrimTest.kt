package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun parabolicRib(name: String, frame: Frame, length: Double, rise: Double, gap: Double): Body {
    val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    val controls = listOf(Vec3(-2.0, rise, 0.0), Vec3(0.0, -rise, 0.0), Vec3(2.0, rise, 0.0))
    val start = Vec2(-2.0, rise)
    val segments = listOf(
        Segment.CurveTo(Vec2(2.0, rise), BSplineCurve(2, knots, controls)),
        Segment.LineTo(Vec2(2.0, 3.0)),
        Segment.LineTo(Vec2(-2.0, 3.0)),
        Segment.LineTo(start),
    )
    val body = Solids.extrude(Profile(ProfileLoop.Path(start, segments)), frame, length, name).orThrow()
    if (gap == 0.0) return body
    val faces = body.faces.map { face ->
        val plane = face.surface as? Plane ?: return@map face
        val on = plane.frame
        if ((on.z dot frame.y) < 1.0 - Tolerance.DEFAULT.angular) return@map face
        Face(Plane(Frame(on.origin + frame.y * gap, on.x, on.y)), face.forward, face.loops, face.name)
    }
    return Body(faces)
}

class SplineTrimTest {
    private val lower = parabolicRib("low", Frame(-Vec3.Y, Vec3.X, -Vec3.Z), 2.0, 0.5, 0.0008)

    private fun upper(depth: Double) = parabolicRib("high", Frame(Vec3.Y * 2.0 - Vec3.Z * depth, Vec3.X, Vec3.Z), 4.0, 1.0, 0.0)

    @Test
    fun aLooseBackDoesNotCloseEitherEndOfTheLens() {
        for (depth in listOf(0.0007, 0.0015, 0.003)) {
            val high = upper(depth)
            // The common thickness is depth minus 1.5 x² / 4 across a length of two.
            val expected = 16.0 / 3 * depth * sqrt(depth / 1.5)
            for ((a, b) in listOf(lower to high, high to lower)) {
                val lens = Booleans.intersect(a, b).orThrow()
                assertEquals(4, lens.faces.size)
                assertEquals(1, lens.shells.size)
                assertEquals(emptyList(), BodyCheck.findings(lens))
                assertEquals(expected, MassProperties.of(lens).volume, Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun theSplinesOnlyMeetLocalTrims() {
        fun pairs(count: Int): Long {
            val remote = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(lower.faces + remote.flatMap { it.faces })
            val high = upper(0.0015)
            val before = BooleanWork.edgePairs
            assertEquals(4, Booleans.intersect(stock, high).orThrow().faces.size)
            return BooleanWork.edgePairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
