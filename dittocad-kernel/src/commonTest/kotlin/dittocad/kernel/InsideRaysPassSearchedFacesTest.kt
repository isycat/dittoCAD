package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Whether a point lies inside a solid is proved by a ray that passes near no face met only by a search where such a ray
 * exists: a post with a fillet round its slanted rim, asked of points through its middle, needs no search along the
 * fillet's pipe for any of them.
 */
class InsideRaysPassSearchedFacesTest {
    @Test
    fun pointsThroughAFilletedPostAreLocatedWithoutSearchingTheFillet() {
        val rounded = filletedPost()
        val points = (-STEPS..STEPS).flatMap { i ->
            (-STEPS..STEPS).flatMap { j -> (1..STEPS).map { k -> Vec3(i * GRID, j * GRID, k * GRID) } }
        }.filter { it.x * it.x + it.y * it.y < INNER * INNER }
        val before = CurveContactWork.distances
        val found = points.map { rounded.locate(it, Tolerance.DEFAULT) }
        val distances = CurveContactWork.distances - before
        assertEquals(points.size, found.count { it == Containment.INSIDE }, "every point through the post's middle lies inside")
        assertTrue(distances <= DISTANCES, "$distances distances asked along rays for ${points.size} points")
    }

    @Test
    fun pointsUnderTheFilletSearchItOnlyWithinItsOwnBox() {
        val rounded = filletedPost()
        val points = (0 until AROUND).flatMap { i ->
            val angle = 2 * PI * i / AROUND
            (1..UP).map { k -> Vec3(RIM * cos(angle), RIM * sin(angle), HEIGHT - k * GRID / 2) }
        }
        val before = CurveContactWork.distances
        val found = points.map { rounded.locate(it, Tolerance.DEFAULT) }
        val distances = CurveContactWork.distances - before
        assertEquals(INSIDE_UNDER_RIM, found.count { it == Containment.INSIDE }, "the points under the rim inside, as each ray found them")
        assertTrue(distances <= UNDER_RIM, "$distances distances asked along rays for ${points.size} points")
    }

    private fun filletedPost(): Body {
        val post = cylinder(RADIUS, HEIGHT)
        val slant = Frame(Vec3(-2 * RADIUS, -2 * RADIUS, TOP), Vec3.X, Vec3(0.0, cos(LEAN), sin(LEAN)))
        val slab = Solids.box(Vec3(4 * RADIUS, 6 * RADIUS, HEIGHT), "slab", slant).orThrow()
        val slanted = Booleans.subtract(post, slab).orThrow()
        return Blends.fillet(slanted, slanted.edges.filter { it.curve is Ellipse }, BALL, "f").orThrow()
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val TOP = 15.0
        const val LEAN = PI / 12
        const val BALL = 1.0
        const val GRID = 1.5
        const val STEPS = 6
        const val INNER = 8.0
        const val RIM = 9.5
        const val AROUND = 24
        const val UP = 6

        /** The points under the rim below its slanted top: the rest lie above it, outside. */
        const val INSIDE_UNDER_RIM = 128

        /** Under the rim most lines pass the fillet: its face's own stretch searched, 1,477; 1,884 over three times its box. */
        const val UNDER_RIM = 1_500L

        /** None: some ray from each point passes near no part of the fillet; 1,915 when the first ray to prove it was taken. */
        const val DISTANCES = 0L
    }
}
