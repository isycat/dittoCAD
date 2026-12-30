package dittocad.kernel

import dittocad.kernel.construct.CarriedFace
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edge of a face carried along with a face moved beside it goes as the face's points go, each asked where on the
 * face it lies. The points of one edge lie side by side: the first is searched for over the whole surface, each after
 * it from the point beside it. An edge followed at thousands of points asked a whole search for each, most of the
 * searches of a fillet resized on a large imported part.
 */
class CarriedEdgeSearchTest {
    @Test
    fun thePointsOfAnEdgeAreSearchedForFromThePointBesideEach() {
        val wall = Cylinder(Frame.WORLD, RADIUS)
        val was = wall.written(Vec3(RADIUS, 0.0, 0.0), 0.0, HEIGHT, outward = true)
        val now = Cylinder(Frame.WORLD, RADIUS + GROWN).written(Vec3(RADIUS + GROWN, 0.0, 0.0), 0.0, HEIGHT, outward = true)
        val laid = CarriedFace.Laid(was, was::parameters, { p, near, within -> was.parametersNear(p, near, within) }, { it })
        val gone = CarriedFace.Gone(laid, was, now)
        val edge = Circle(Frame(Vec3.Z * (HEIGHT / 2), Vec3.X, Vec3.Y), RADIUS).asCubic(-PI / 4, PI / 4, FIT)
        val goes = gone.along(edge, FIT)
        val before = was.searches
        val moves = (0..POINTS).map { edge.from + (edge.to - edge.from) * it / POINTS }.map { it to goes(it) }
        val searched = was.searches - before
        moves.forEach { (t, by) ->
            assertTrue(by.distanceTo(gone(edge.point(t))) <= SAME, "the point at $t goes as the face's point there goes")
        }
        assertEquals(1L, searched, "whole searches of the surface for ${moves.size} points of one edge")
    }

    private companion object {
        const val RADIUS = 9.0
        const val GROWN = 0.5
        const val HEIGHT = 4.0
        const val FIT = 1e-9
        const val POINTS = 200
        const val SAME = 1e-9
    }
}
