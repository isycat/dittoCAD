package dittocad.kernel.geometry

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TorusTrimTest {
    private val fit = Tolerance.DEFAULT
    private val contact = Vec3(0.0, 2.0, 0.5)

    private fun band(x: Double, name: String): Body {
        val width = PI / 18
        val from = atan2(contact.y, -x) - width / 2
        val outer = Vec2(2.8, 0.4)
        val arc = Segment.ArcTo(Vec2(2.2, 0.4), Vec2(2.5, 0.0), true)
        val profile = Profile(ProfileLoop.Path(outer, listOf(arc, Segment.LineTo(outer))))
        val start = Frame(Vec3.X * x, Vec3(cos(from), sin(from), 0.0), Vec3.Z)
        return Solids.revolve(profile, start, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), width, name).orThrow()
    }

    @Test
    fun aWiderContactIsTrimmedAtTheSameFourEdges() {
        val first = band(-1.5, "a")
        val second = band(1.5, "b")
        val face = first.faces.single { it.surface is Torus }
        val other = second.faces.single { it.surface is Torus }
        fun cuts() = Arrangement(first, second, fit).crossings(face).filter { it.curve is TouchingBranch }
        forgetLately()
        val start = TracingWork.cells
        val cold = cuts()
        val spent = TracingWork.cells - start
        assertEquals(4, cold.size)
        forgetLately()
        val side = Vec3(0.8, 0.8, 0.2)
        intersect(other.surface, face.surface, fit, Aabb(contact - side, contact + side))
        val cells = TracingWork.cells
        val reused = cuts()
        assertTrue(TracingWork.cells - cells < spent)
        assertEquals(cold.size, reused.size)
        for (edge in cold) {
            assertTrue(reused.any { it.distanceTo(edge.midpoint) <= fit.linear })
            assertTrue(reused.any { it.distanceTo(edge.startVertex.position) <= fit.linear })
            assertTrue(reused.any { it.distanceTo(edge.endVertex.position) <= fit.linear })
        }
        forgetLately()
    }
}
