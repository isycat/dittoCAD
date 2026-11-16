package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.KERNEL_STOPPED
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * A slanted block whose upright edges are rounded and whose top's edges are rounded smaller, each corner where they
 * meet a torus written as a B-spline, as a file gives such a patch: its corners on the top meet the top, a round and
 * the patch alone, with one line the faces there touch along or none, as Plaque de base's do. A move that makes the
 * patches anew places those corners from the faces already made, never from the patch itself, whose making asked for
 * them (a move of Plaque de base's face48, face96 or face97 ran out of stack so).
 */
class TorusPatchTest {
    private val block: Body = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(50.0, 30.0), Vec2(10.0, 30.0))),
        Frame.WORLD,
        20.0,
        "p",
    ).orThrow()

    private val rounded: Body = run {
        val (top, bottom) = listOf("p.top", "p.bottom").map { name -> block.faces.single { it.name == FaceName(name) } }
        val upright = Blends.fillet(block, block.edges.filter { it !in top.edges && it !in bottom.edges }, 3.0, "u").orThrow()
        Blends.fillet(upright, upright.faces.single { it.name == top.name }.edges, 2.0, "f").orThrow()
    }

    /** [rounded] with each torus written as a B-spline. */
    private val filed: Body = Body(
        rounded.faces.map { face ->
            val torus = face.surface as? Torus ?: return@map face
            val written = torusAsBSpline(torus, face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble())
            val at = face.edges.first().midpoint
            Face(written, (written.normal(written.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
        },
    )

    @Test
    fun aPatchsCornersAreFoundFromTheFacesMadeBeforeIt() {
        assertEquals(4, filed.faces.count { it.surface is BSplineSurface }, "the block's corner patches")
        (0..3).map { FaceName("p.side$it") }.plus(FaceName("p.top")).forEach { face ->
            listOf(0.5, -0.5).forEach { distance ->
                when (val moved = Shells.moveFace(filed, face, distance)) {
                    is Outcome.Done -> assertNear(
                        Shells.moveFace(rounded, face, distance).orThrow().properties.volume,
                        checkedProperties(moved.value).volume,
                        1e-9,
                        "${face.value} moved $distance, beside the block whose corners are tori:",
                    )
                    is Outcome.Failed -> assertFalse(KERNEL_STOPPED in moved.failure.message, "${face.value} moved $distance")
                }
            }
        }
    }
}

/** [torus] as a rational B-spline of degree 2 each way, its seams away from [middle]: round the axis, and inside the tube. */
internal fun torusAsBSpline(torus: Torus, middle: Vec3): BSplineSurface {
    val z = torus.frame.z
    val x = (torus.frame.origin - middle).let { it - z * (it dot z) }.normalized()
    val y = z cross x
    val half = sqrt(0.5)
    val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
    val tube = round.map { (a, b) -> -a to -b }
    val weights = List(round.size) { if (it % 2 == 0) 1.0 else half }
    val knots = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
    val net = round.map { (a, b) ->
        tube.map { (out, up) -> torus.frame.origin + (x * a + y * b) * (torus.major + torus.minor * out) + z * (torus.minor * up) }
    }
    return BSplineSurface(2, 2, knots, knots, net, weights.map { a -> weights.map { b -> a * b } })
}
