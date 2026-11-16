package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.displaced
import dittocad.kernel.geometry.refined
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How near its edges each corner patch is fitted, as a file's patches are: a micron. */
private const val FIT = 1e-6

/** How far the volume of a block whose corners are fitted may lie from the block's own, as a share: the fit's. */
private const val ROUGH = 1e-7

/** The block's height. */
private const val HEIGHT = 20.0

/** How many pieces a patch is fitted in each way, and how many points it is fitted to each way. */
private const val PIECES = 16
private const val POINTS = 48

/**
 * A drafted block whose upright edges are rounded and whose top's edges are rounded smaller, each corner where they
 * meet a B-spline fitted to the ball's sweep, as Plaque de base's are: moved by its top, the rounds along the top are
 * made anew and the upright ones stay, and each patch's corners on the top meet the top, a round made anew and the
 * patch alone, as Plaque de base's face465 does when its face48 moves. Placing such a corner asked the patch for its
 * own surface, which it was making, until the stack ran out. Such a corner lies where the one line there crosses the
 * end of the round made anew, through the patch's corner further along it, and the move is made.
 */
class PipePatchTest {
    private val filed: Body = Body(rounded(HEIGHT).faces.map { face -> if (face.surface is Pipe) fitted(face) else face })

    @Test
    fun aPatchsCornerBesideTheTopAndARoundMadeAnewIsFoundWithoutThePatch() {
        val patches = filed.faces.filter { it.surface is BSplineSurface }
        assertEquals(4, patches.size, "the block's corner patches")
        assertTrue(patches.all { patch -> patch.edges.all { edge -> offOf(patch, edge) <= FIT } }, "each patch lies on its edges")
        listOf(0.5, -0.5, 0.005).forEach { distance ->
            val moved = Shells.moveFace(filed, FaceName("box.top"), distance, Tolerance(linear = FIT)).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved, Tolerance(linear = FIT)), "the top moved $distance")
            // The block drafted from the same foot, as tall as the move makes it, rounded the same.
            val made = rounded(HEIGHT + distance).properties.volume
            assertNear(made, moved.properties.volume, ROUGH, "the top moved $distance, beside the block made that tall:")
        }
    }

    /** The block [height] tall drafted, its upright edges rounded and then its top's. */
    private fun rounded(height: Double): Body {
        val sides = (0..3).map { FaceName("box.side$it") }.toSet()
        val drafted = Shells.draft(box(40.0, 30.0, height), sides, PI / 36, Frame.WORLD).orThrow()
        val (top, bottom) = listOf("box.top", "box.bottom").map { name -> drafted.faces.single { it.name == FaceName(name) } }
        val upright = Blends.fillet(drafted, drafted.edges.filter { it !in top.edges && it !in bottom.edges }, 3.0, "u").orThrow()
        return Blends.fillet(upright, upright.faces.single { it.name == top.name }.edges, 2.0, "f").orThrow()
    }

    /** [face], a sweep of a ball round an ellipse, as a B-spline through its edges: a torus moved onto the sweep. */
    private fun fitted(face: Face): Face {
        val pipe = face.surface as Pipe
        val spine = pipe.spine as Ellipse
        val middle = face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble()
        val round = Torus(Frame.fromZ(spine.frame.origin, spine.frame.x cross spine.frame.y), (spine.major + spine.minor) / 2, pipe.radius)
        val start = torusAsBSpline(round, middle)
        val uvs = face.edges.flatMap { edge -> (edge.start..edge.end).points().map { start.parameters(edge.curve.point(it)) } }
        // The fit reaches a little past the edges, so that they lie inside it.
        val u = uvs.minOf { it.x } - MARGIN..uvs.maxOf { it.x } + MARGIN
        val v = uvs.minOf { it.y } - MARGIN..uvs.maxOf { it.y } + MARGIN
        val finer = start.refined(u.pieces(), v.pieces())
        val grid = u.points().flatMap { a -> v.points().map { b -> Vec2(a, b) } }
        val fit = (0 until STEPS).fold(finer) { surface, _ ->
            surface.displaced(grid.map { uv -> surface.point(uv).let { p -> uv to pipe.point(pipe.parameters(p)) - p } }) { Vec3.ZERO }
        }
        val at = face.edges.first().midpoint
        return Face(fit, (fit.normal(fit.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
    }

    private fun ClosedFloatingPointRange<Double>.pieces(): List<Double> = (1 until PIECES).map { at(it.toDouble() / PIECES) }

    private fun ClosedFloatingPointRange<Double>.points(): List<Double> = (0..POINTS).map { at(it.toDouble() / POINTS) }

    private fun ClosedFloatingPointRange<Double>.at(share: Double): Double = start + (endInclusive - start) * share

    private fun offOf(patch: Face, edge: Edge): Double =
        (edge.start..edge.end).points().maxOf { abs(patch.surface.signedDistance(edge.curve.point(it))) }

    private companion object {
        const val MARGIN = 0.02
        const val STEPS = 4
    }
}
