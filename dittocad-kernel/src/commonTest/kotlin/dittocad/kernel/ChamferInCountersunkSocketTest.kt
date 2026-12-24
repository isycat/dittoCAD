package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chamfer up an inside corner of a hexagon socket whose mouth is countersunk almost out to the corners: the sliver of flat
 * face left at the corner is narrower than the chamfer, which ends on the countersink beyond it.
 */
class ChamferInCountersunkSocketTest {
    private fun corner(at: Int) = Vec2(CORNER * cos(at * PI / 3), CORNER * sin(at * PI / 3))

    private fun socketed(): Body {
        val block = Solids.box(Vec3(24.0, 24.0, DEEP + 3.0), "block", Frame(Vec3(-12.0, -12.0, -3.0), Vec3.X, Vec3.Y)).orThrow()
        val hexagon = Profile.polygon((0 until 6).map(::corner))
        val socket = Solids.extrude(hexagon, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), DEEP + 1.0, "socket").orThrow()
        val outline = Profile.polygon(listOf(Vec2(0.0, DEEP - MOUTH), Vec2(MOUTH + 1.0, DEEP + 1.0), Vec2(0.0, DEEP + 1.0)))
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val sink = Solids.revolve(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), upright, 2 * PI, "sink").orThrow()
        return Booleans.subtract(Booleans.subtract(block, socket).orThrow(), sink).orThrow()
    }

    /** What fills the corner between the two walls, each column of it up to the countersink over it. */
    private fun filled(): Double {
        val at = corner(0)
        val ways = listOf(corner(1), corner(5)).map { (it - at) * (1 / CORNER) }
        val step = SIZE / STEPS
        val cell = step * step * sin(2 * PI / 3)
        return (0 until STEPS).sumOf { i ->
            (0 until STEPS - i).sumOf { j ->
                val out = (at + ways[0] * ((i + 0.5) * step) + ways[1] * ((j + 0.5) * step)).length
                min(DEEP, DEEP - MOUTH + out) * cell * (if (i + j == STEPS - 1) 0.5 else 1.0)
            }
        }
    }

    @Test
    fun aChamferEndsOnTheCountersinkPastASliverOfFlatFace() {
        val before = socketed()
        val edge = before.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x > CORNER - 1e-6 && abs(it.position.y) < 1e-6 }
        }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        assertEquals(filled(), MassProperties.of(after).volume - MassProperties.of(before).volume, 1e-3)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size, after.faces.size, "the bevel joins the countersink's two pieces beside the corner into one")
    }

    private companion object {
        const val CORNER = 7.0
        const val DEEP = 8.0
        const val MOUTH = 6.95
        const val SIZE = 0.5
        const val STEPS = 200
    }
}
