package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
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
import kotlin.test.Test
import kotlin.test.assertTrue

private const val MAJOR = 587.0
private const val MINOR = 450.0
private const val GAP = 0.02
private const val FROM_U = 2.0
private const val TO_U = 2.7

/**
 * A face one of whose edges stops a fiftieth of a millimetre short of its corner, as a file's edges do within the
 * accuracy it gives. Its area is out by no more than the gap is wide along the face, wherever round its surface the
 * face lies (two faces at the inside of a torus in a public robot arm file measured 135 mm² less than they cover, a
 * twentieth of one of them: the gap's width of the whole tube from its outside).
 */
class GappedCornerAreaTest {
    private fun around(u: Double) = Vec3(cos(u), sin(u), 0.0)

    /** A surface with its sides at a level of v, by u, and its sides at a u, by v. */
    private class Sided(val surface: Surface, val along: (Double) -> Curve, val across: (Double) -> Curve)

    /**
     * The face from [FROM_U] to [TO_U] and from [low] to [high] in v on [sided]'s surface, whose side at [high] stops
     * [short] of the corner it ends at.
     */
    private fun patch(sided: Sided, low: Double, high: Double, short: Double): Face {
        val corner = { u: Double, v: Double -> Vertex(sided.surface.point(Vec2(u, v))) }
        val (a, b) = corner(FROM_U, low) to corner(TO_U, low)
        val (c, d) = corner(TO_U, high) to corner(FROM_U, high)
        val loop = Loop(
            listOf(
                Coedge(Edge(sided.along(low), FROM_U, TO_U, a, b), true),
                Coedge(Edge(sided.across(TO_U), low, high, b, c), true),
                Coedge(Edge(sided.along(high), FROM_U + short, TO_U, d, c), false),
                Coedge(Edge(sided.across(FROM_U), low, high, a, d), false),
            ),
        )
        return Face(sided.surface, true, listOf(loop), FaceName("patch"))
    }

    /** [face] measures what it [covered] whole, but for no more than the strip its side stops [short] by. */
    private fun assertCovers(face: Face, covered: Double, short: Double) {
        val gap = covered * short / (TO_U - FROM_U)
        assertTrue(abs(face.area() - covered) <= gap * 1.01, "the face measures ${face.area()}, and covers $covered but for $gap")
    }

    @Test
    fun aFaceAtTheInsideOfATorusIsOutByNoMoreThanItsGap() {
        val torus = Torus(Frame.WORLD, MAJOR, MINOR, seam = -0.1)
        val low = 3.06
        val ring = { v: Double -> Circle(Frame.WORLD.copy(origin = Vec3.Z * (MINOR * sin(v))), MAJOR + MINOR * cos(v)) }
        val tube = { u: Double -> Circle(Frame(around(u) * MAJOR, around(u), Vec3.Z), MINOR) }
        val short = GAP / (MAJOR - MINOR)
        val covered = MINOR * (TO_U - FROM_U) * (MAJOR * (PI - low) - MINOR * sin(low))
        assertCovers(patch(Sided(torus, ring, tube), low, PI, short), covered, short)
    }

    @Test
    fun aFaceHighOnABallIsOutByNoMoreThanItsGap() {
        val ball = Sphere(Frame.WORLD, MINOR)
        val (low, high) = 1.0 to 1.1
        val ring = { v: Double -> Circle(Frame.WORLD.copy(origin = Vec3.Z * (MINOR * sin(v))), MINOR * cos(v)) }
        val meridian = { u: Double -> Circle(Frame(Vec3.ZERO, around(u), Vec3.Z), MINOR) }
        val short = GAP / (MINOR * cos(high))
        val covered = MINOR * MINOR * (TO_U - FROM_U) * (sin(high) - sin(low))
        assertCovers(patch(Sided(ball, ring, meridian), low, high, short), covered, short)
    }
}
