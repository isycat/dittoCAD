package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LONG = 20.0
private const val DEEP = 10.0
private const val TALL = 10.0

/** The upright round at the block's corner, and the round along its top, which wraps round that one at the corner. */
private const val UPRIGHT = 3.0
private const val ROUND = 1.0

/** How far off square the block's end leans, so that a pull of its front slides the upright round along the end. */
private const val LEAN = PI / 18

/** How far the file drops the patch's middle control points under the top: it meets the top at a crease, as a loose fit does. */
private const val LOOSE = 0.06

/**
 * A file's round where the top's round wraps round an upright round at a corner, written as a B-spline fitted so
 * loosely that it meets the top at a crease, as Lengőkar's corner patches meet their flat face: the upright round is
 * its one side. Pulling the front makes the upright round anew along the leaning end, and the patch anew between where
 * the rounds then lie, as it is made on the block whose patch is fitted closely.
 */
class CornerRoundFittedLooselyTest {
    private fun block(): Body {
        val lean = Vec3(cos(LEAN), sin(LEAN), 0.0)
        val end = Solids.box(Vec3(4 * LONG, 4 * LONG, TALL + 2.0), "end", Frame(Vec3(0.0, -LONG, -1.0), lean, Vec3.Z cross lean)).orThrow()
        val block = Booleans.intersect(box(LONG + 10.0, DEEP, TALL, Vec3(-5.0, 0.0, 0.0)), end).orThrow()
        val corner = block.edges.filter { abs(it.midpoint.z - TALL / 2) < 1e-9 }.minBy { it.midpoint.x + it.midpoint.y }
        val upright = Blends.fillet(block, listOf(corner), UPRIGHT, "u").orThrow()
        return Blends.fillet(upright, upright.faces.single { it.name == FaceName("box.top") }.edges, ROUND, "r").orThrow()
    }

    /** [body] with its patch written as a B-spline: the same torus where [drop] is 0, else its middle control points dropped by it. */
    private fun filed(body: Body, drop: Double): Body = Body(
        body.faces.map { face ->
            val torus = face.surface as? Torus ?: return@map face
            val written = torus.written(face.edges.first().midpoint, face.forward)
            val fitted = written.copy(net = written.net.map { row -> row.mapIndexed { j, p -> if (j == 3) p - Vec3.Z * drop else p } })
            Face(fitted, face.forward, face.loops, face.name)
        },
    )

    @Test
    fun aCornerPatchWithOneSideIsMadeAnewBetweenWhereItsRoundsThenLie() {
        val block = block()
        val close = filed(block, 0.0)
        val loose = filed(block, LOOSE)
        assertEquals(1, loose.faces.count { it.surface is BSplineSurface }, "the corner's patch")
        listOf(0.5, -0.5).forEach { distance ->
            val made = Shells.moveFace(close, FaceName("box.side0"), distance).orThrow()
            val moved = Shells.moveFace(loose, FaceName("box.side0"), distance).orThrow()
            assertNear(
                MassProperties.of(made).volume - MassProperties.of(close).volume,
                MassProperties.of(moved).volume - MassProperties.of(loose).volume,
                1e-9,
                "the front pulled $distance, beside the block whose patch is fitted closely:",
            )
        }
    }
}
