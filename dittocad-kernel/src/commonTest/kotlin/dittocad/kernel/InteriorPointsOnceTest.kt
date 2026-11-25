package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DEGREE = 3
private const val PITCH = 2.0
private const val LOW = 0.2
private const val HIGH = 0.8
private const val POINTS = 30

/**
 * Points inside a face on a B-spline are found by crossing its rim along lines of its parameters, each crossing a search
 * of the surface. Finding a file's blends compares each try's solid with the file's, face by face, and asked the same
 * faces for their points at every try: opening a file of curved walls spent most of its blend search there. A face's
 * points are found once, for it and for each face made again on its surface with its loops. The work is counted.
 */
class InteriorPointsOnceTest {
    private val knots = List(DEGREE + 1) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(DEGREE + 1) { 1.0 }
    private val along = knots.size - DEGREE - 1

    /** A sheet of hills, cubic each way. */
    private val hills = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { j -> Vec3(i * PITCH, j * PITCH, sin(i * 0.9) * cos(j * 0.7)) } },
    )

    private fun side(from: Vec2, to: Vec2, start: Vertex, end: Vertex): Edge {
        val points = (0 until POINTS).map { hills.point(from + (to - from) * (it.toDouble() / (POINTS - 1))) }
        val inner = (1 until POINTS - DEGREE).map { it.toDouble() / (POINTS - DEGREE) }
        val curve = BSplineCurve(DEGREE, List(DEGREE + 1) { 0.0 } + inner + List(DEGREE + 1) { 1.0 }, points)
        return Edge(curve, curve.from, curve.to, start, end)
    }

    /** The square of the sheet's parameters from [LOW] to [HIGH] each way. */
    private fun square(): Face {
        val corners = listOf(Vec2(LOW, LOW), Vec2(HIGH, LOW), Vec2(HIGH, HIGH), Vec2(LOW, HIGH))
        val vertices = corners.map { Vertex(hills.point(it)) }
        val edges = corners.indices.map { side(corners[it], corners[(it + 1) % 4], vertices[it], vertices[(it + 1) % 4]) }
        return Face(hills, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("square"))
    }

    private fun <T> worked(run: () -> T): Pair<T, Long> {
        val before = BasisWork.filled
        return run() to BasisWork.filled - before
    }

    @Test
    fun aFacesInteriorPointsAreFoundOnceForItAndTheFacesMadeAgainLikeIt() {
        val face = square()
        face.rim
        val (first, finding) = worked { face.interiorPoints() }
        assertTrue(first.isNotEmpty() && finding > 0L, "points found: ${first.size}, by $finding")
        val (again, asked) = worked { face.interiorPoints() }
        assertEquals(first, again, "the same points")
        assertEquals(0L, asked, "work asking again")
        val (madeAgain, sharing) = worked { face.withLoops(face.loops).interiorPoints() }
        assertEquals(first, madeAgain, "the same points for the face made again")
        assertEquals(0L, sharing, "work for the face made again")
    }

    /**
     * A file's solid is renamed into the part that holds it and placed there: its faces renamed hold the same points, and
     * placed, the same points placed, found from the file's faces without another search.
     */
    @Test
    fun aRenamedOrPlacedFaceTakesItsPointsFromTheFacesOwn() {
        val face = square()
        val solid = Body(listOf(face))
        val turn = Transform.rotation(Vec3.Z, 0.7, Vec3(1.0, 2.0, 0.0)) after Transform.translation(Vec3(5.0, -3.0, 2.0))
        val (points, finding) = worked { face.interiorPoints() }
        assertTrue(finding > 0L, "points found by $finding")
        val (renamed, renaming) = worked { solid.renamed { FaceName("part/" + it.value) }.faces.single().interiorPoints() }
        assertEquals(points, renamed, "the renamed face's points")
        assertEquals(0L, renaming, "work for the renamed face")
        val (placed, placing) = worked { solid.transformed(turn).faces.single().interiorPoints() }
        assertEquals(points.map(turn::point), placed, "the placed face's points")
        assertEquals(0L, placing, "work for the placed face")
    }

    /**
     * Where the rim crosses a line of the surface's parameters is found along each piece of it, from where the piece is
     * drawn there, as the rim's own points were: no point of it asks a search of the whole surface.
     */
    @Test
    fun aRimCrossingSearchesItsPiecesPointsFromWhereTheyAreDrawn() {
        val face = square()
        val rim = face.rim
        val before = hills.searches
        val crossings = rim.crossings(0.5).sorted()
        assertEquals(2, crossings.size, "crossings: $crossings")
        assertTrue(abs(crossings[0] - LOW) < 1e-5 && abs(crossings[1] - HIGH) < 1e-5, "crossings: $crossings")
        assertEquals(0L, hills.searches - before, "whole searches of the surface")
    }

    /**
     * A face placed by a motion that keeps lengths lies on its surface placed, whose parameters are the face's own: its
     * rim is the face's drawn through its points placed, and its edges stray off it as far. Neither is searched again.
     */
    @Test
    fun aPlacedFaceTakesItsRimAndStraysFromTheFacesOwn() {
        val face = square()
        val turn = Transform.rotation(Vec3.Z, 0.7, Vec3(1.0, 2.0, 0.0)) after Transform.translation(Vec3(5.0, -3.0, 2.0))
        val strays = face.strays
        val crossings = face.rim.crossings(0.5)
        val placed = Body(listOf(face)).transformed(turn).faces.single()
        val (placedStrays, placing) = worked { placed.rim to placed.strays.values.sorted() }
        assertEquals(strays.values.sorted(), placedStrays.second, "how far the placed face's edges stray")
        assertEquals(0L, placing, "work for the placed face's rim and strays")
        val placedCrossings = placed.rim.crossings(0.5)
        assertEquals(crossings.size, placedCrossings.size, "crossings: $placedCrossings")
        assertTrue(crossings.zip(placedCrossings).all { (a, b) -> abs(a - b) < 1e-9 }, "crossings: $crossings, placed: $placedCrossings")
    }
}
