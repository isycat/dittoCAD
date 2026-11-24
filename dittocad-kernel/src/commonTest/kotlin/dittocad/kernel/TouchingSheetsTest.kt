package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A tube bent back on itself as a hairpin, one B-spline surface whose two straight legs lie side by side and touch
 * along a line, as the turns of a coil a file writes as one surface touch along a helix (cut bench key ring). The
 * surface has two sheets there, within the tolerance of each other a long way either side of the line, and a point
 * of one has its nearest point on either. Its ends are cut off by slanted flat caps, and its face closes on itself
 * along a seam on the legs' outer sides.
 *
 * A cap moved meets the tube anew in a loop that touches the other leg: that loop is followed, and each of its points
 * found, on its own leg's sheet (found by each sheet's nearest point, it ran on round the other leg). The cap's
 * corner slides along the seam (steps towards where the cap meets the tube settle beside it, off the seam).
 */
class TouchingSheetsTest {
    @Test
    fun theCapOfTheShorterLegMovedInMovesAcrossTheOtherLeg() = assertMoves(LEFT, -BY)

    @Test
    fun theCapOfTheShorterLegMovedOutMovesAcrossTheOtherLeg() = assertMoves(LEFT, BY)

    /** The longer leg's cap, whose plane crosses the surface carried on past the shorter leg's end. */
    @Test
    fun theCapOfTheLongerLegMovedInMovesBesideTheOtherLegsSurface() = assertMoves(RIGHT, -BY)

    @Test
    fun theCapOfTheLongerLegMovedOutMovesBesideTheOtherLegsSurface() = assertMoves(RIGHT, BY)

    /** [cap] moved [by]: the tube is sound, its corner on the seam, and its volume changes by the cap's area times [by]. */
    private fun assertMoves(cap: String, by: Double) {
        val body = hairpin()
        val before = checkedProperties(body).volume
        val moved = Shells.moveFace(body, FaceName(cap), by).orThrow()
        val findings = BodyCheck.findings(moved)
        assertTrue(findings.isEmpty(), "moved $by, the tube is sound: $findings")
        val grown = MassProperties.of(moved).volume - before
        val share = PI * RADIUS * RADIUS / cos(SLANT) * by
        assertTrue(abs(grown - share) <= abs(share) * CLOSE, "moved $by, grew $grown of $share")
    }

    /**
     * The tube: a section circle of [RADIUS] swept along a path in the plane z 0 that runs down the right leg at x
     * [RADIUS] from y -[REACH], bends round above and comes back down the left leg at x -[RADIUS]; the legs, straight from y
     * -[REACH] to -[REACH] / 3, touch along x 0. Quadratic both ways, its section exact.
     */
    private fun tube(): BSplineSurface {
        val third = REACH / 3
        val path = listOf(
            Vec3(RADIUS, -REACH, 0.0),
            Vec3(RADIUS, -2 * third, 0.0),
            Vec3(RADIUS, 0.0, 0.0),
            Vec3(4 * RADIUS, BEND, 0.0),
            Vec3(-4 * RADIUS, BEND, 0.0),
            Vec3(-RADIUS, 0.0, 0.0),
            Vec3(-RADIUS, -2 * third, 0.0),
            Vec3(-RADIUS, -REACH, 0.0),
        )
        val outward = listOf(Vec3.X, Vec3.X, Vec3.X, Vec3(1.0, 1.0, 0.0).normalized(), Vec3(-1.0, 1.0, 0.0).normalized()) +
            List(3) { Vec3(-1.0, 0.0, 0.0) }
        val half = sqrt(0.5)
        val section = listOf(
            1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0,
            1.0 to 0.0,
        )
        val weights = List(section.size) { if (it % 2 == 0) 1.0 else half }
        val net = section.map { (a, b) -> path.indices.map { j -> path[j] + outward[j] * (RADIUS * a) + Vec3.Z * (RADIUS * b) } }
        val knotsU = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0).map { it * PI / 2 }
        val knotsV = listOf(0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 6.0, 6.0)
        return BSplineSurface(2, 2, knotsU, knotsV, net, weights.map { w -> List(path.size) { w } })
    }

    /**
     * A cap across a leg at height [y], the leg at x [leg] times [RADIUS], leaning [SLANT] from square to it about x:
     * the ellipse it cuts from the leg, starting on the seam, and its plane, whose normal points down the leg.
     */
    private fun cap(y: Double, leg: Double): Pair<Ellipse, Plane> {
        val centre = Vec3(leg * RADIUS, y, 0.0)
        val across = Vec3(0.0, sin(SLANT), cos(SLANT))
        val plane = Plane(Frame(centre, Vec3.X, across))
        return Ellipse(Frame(centre, across, Vec3.X * leg), RADIUS / cos(SLANT), RADIUS) to plane
    }

    /** The parameter along the tube where [leg]'s cap at height [y] crosses its seam: the legs run straight there. */
    private fun seamAt(tube: BSplineSurface, y: Double, leg: Double): Double {
        val seam = checkNotNull(tube.seam)
        val (from, to) = if (leg > 0.0) 0.0 to 2.0 else 4.0 to 6.0
        return (0 until HALVINGS).fold(from to to) { (a, b), _ ->
            val middle = (a + b) / 2
            val past = { t: Double -> seam.point(t).y - (y + seam.point(t).z * sin(SLANT) / cos(SLANT)) }
            if (past(a) * past(middle) <= 0.0) a to middle else middle to b
        }.let { (a, b) -> (a + b) / 2 }
    }

    /** The hairpin solid: the tube's face between the caps, and the two caps. */
    private fun hairpin(): Body {
        val tube = tube()
        val seam = checkNotNull(tube.seam)
        val (rightEdge, rightPlane) = cap(RIGHT_CAP, 1.0)
        val (leftEdge, leftPlane) = cap(LEFT_CAP, -1.0)
        val (from, to) = seamAt(tube, RIGHT_CAP, 1.0) to seamAt(tube, LEFT_CAP, -1.0)
        val (start, end) = Vertex(seam.point(from)) to Vertex(seam.point(to))
        val around = PI / 2
        val right = Edge(rightEdge, around, around + 2 * PI, start, start)
        val left = Edge(leftEdge, around, around + 2 * PI, end, end)
        val along = Edge(seam, from, to, start, end)
        // In the tube's parameters its loop runs up u along the right cap, up v along the seam, back along the left
        // cap and back down the seam: round its natural normal.
        val runsUp = { edge: Edge, v: Double ->
            val (du, _) = tube.derivatives(Vec2(0.0, v))
            (edge.curve.derivative(edge.start) dot du) > 0.0
        }
        val natural = tube.normal(Vec2(0.0, from))
        val forward = (natural dot Vec3.X) > 0.0
        val loop =
            Loop(listOf(Coedge(right, runsUp(right, from)), Coedge(along, true), Coedge(left, !runsUp(left, to)), Coedge(along, false)))
        val side = Face(tube, forward, listOf(if (forward) loop else loop.reversed()), FaceName(SIDE))
        return Body(listOf(side, capFace(RIGHT, rightPlane, right), capFace(LEFT, leftPlane, left)))
    }

    /** A cap face on [plane] round [rim], facing down its leg. */
    private fun capFace(name: String, plane: Plane, rim: Edge): Face {
        val outward = plane.frame.z
        val curve = rim.curve as Ellipse
        val loop = Loop(listOf(Coedge(rim, (curve.frame.z dot outward) > 0.0)))
        return Face(plane, true, listOf(loop), FaceName(name))
    }

    private companion object {
        const val RADIUS = 1.0
        const val REACH = 12.0
        const val BEND = 8.0
        const val RIGHT_CAP = -10.0
        const val LEFT_CAP = -6.0
        const val SLANT = PI / 6
        const val BY = 0.05
        const val SIDE = "side"
        const val RIGHT = "right cap"
        const val LEFT = "left cap"
        const val HALVINGS = 60

        /** How near the volume's change comes to the cap's area times the move, as a share of it. */
        const val CLOSE = 1e-4
    }
}
