package dittocad.kernel

import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Vec2
import dittocad.kernel.mesh.Triangulation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The triangulation a face's mesh is made by, on outlines with holes as a face laid flat gives them: uneven outlines,
 * round holes whose points lie on one circle, and a grid's rows and columns, where the in-circle test is undecided.
 */
class TriangulationTest {
    /** An outline round [centre], counterclockwise, each of its [count] points its own distance out between [near] and [far]. */
    private fun outline(random: Random, centre: Vec2, count: Int, near: Double, far: Double): List<Vec2> = List(count) { k ->
        val angle = 2 * PI * k / count
        centre + Vec2(cos(angle), sin(angle)) * (near + (far - near) * random.nextDouble())
    }

    private fun circle(centre: Vec2, radius: Double, count: Int): List<Vec2> =
        List(count) { k -> centre + Vec2(cos(2 * PI * k / count), sin(2 * PI * k / count)) * radius }

    /** [count] round holes spread evenly round the origin from the angle [turned], each of the radius and points [sized] gives. */
    private fun holes(count: Int, turned: Double, sized: () -> Pair<Double, Int>): List<List<Vec2>> = List(count) { k ->
        val angle = turned + 2 * PI * k / count
        sized().let { (radius, points) -> circle(Vec2(cos(angle), sin(angle)) * HOLES_OUT, radius, points) }
    }

    private fun area(polygon: List<Vec2>): Double = (polygon + polygon.first()).zipWithNext { a, b -> a cross b }.sum() / 2

    private class Meshed(val triangulation: Triangulation, val loops: List<List<Int>>)

    private fun meshed(loops: List<List<Vec2>>, inner: List<Vec2> = emptyList()): Meshed {
        val triangulation = Triangulation(loops.flatten() + inner)
        val indices = loops.map { it.map(triangulation::insert) }
        indices.forEach { loop -> (loop + loop.first()).zipWithNext().forEach { (from, to) -> triangulation.constrain(from, to) } }
        triangulation.removeOutside()
        return Meshed(triangulation, indices)
    }

    /** Every triangle counterclockwise and not flat, the triangles' area the outline's less its holes', every boundary piece a kept side. */
    private fun assertCovers(meshed: Meshed, loops: List<List<Vec2>>, case: String) {
        val triangulation = meshed.triangulation
        val points = triangulation.points
        val live = triangulation.live
        live.forEach { index ->
            val (a, b, c) = triangulation.triangle(index)!!.map(points::get)
            assertTrue(Predicates.orient2d(a, b, c) > 0, "$case: triangle $index turns counterclockwise")
        }
        val expected = abs(area(loops.first())) - loops.drop(1).sumOf { abs(area(it)) }
        val covered = live.sumOf { index -> area(triangulation.triangle(index)!!.map(points::get)) }
        assertEquals(expected, covered, expected * 1e-12, "$case: the triangles' area")
        val kept = live.flatMap { index ->
            val triangle = triangulation.triangle(index)!!
            (0 until 3).filter { triangulation.isConstrained(index, it) }.map { setOf(triangle[it], triangle[(it + 1) % 3]) }
        }.toSet()
        val boundary = meshed.loops.flatMap { loop -> (loop + loop.first()).zipWithNext { a, b -> setOf(a, b) } }.toSet()
        assertEquals(boundary, kept, "$case: the kept sides are the boundary's pieces")
    }

    @Test
    fun anUnevenOutlineWithRoundHolesIsCoveredOnceByItsTriangles() {
        repeat(40) { seed ->
            val random = Random(seed)
            val holes = holes(1 + seed % 4, seed.toDouble()) { 0.2 + 1.5 * random.nextDouble() to 6 + random.nextInt(30) }
            val loops = listOf(outline(random, Vec2(0.0, 0.0), 8 + random.nextInt(60), 8.0, 14.0)) + holes
            assertCovers(meshed(loops), loops, "seed $seed")
        }
    }

    @Test
    fun pointsPutInsideAfterwardsKeepTheBoundaryAndTheCover() {
        repeat(40) { seed ->
            val random = Random(seed)
            val holes = holes(1 + seed % 3, seed.toDouble()) { 0.05 + random.nextDouble() to 5 + random.nextInt(20) }
            val loops = listOf(outline(random, Vec2(0.0, 0.0), 8 + random.nextInt(40), 8.0, 14.0)) + holes
            val meshed = meshed(loops)
            val triangulation = meshed.triangulation
            // As refinement does: a point at the middle of a triangle, sought from that triangle, round after round.
            repeat(3) {
                triangulation.live.forEach { index ->
                    val corners = triangulation.triangle(index)?.map(triangulation.points::get) ?: return@forEach
                    triangulation.insert(Vec2(corners.sumOf { it.x } / 3, corners.sumOf { it.y } / 3), index)
                }
                assertCovers(meshed, loops, "seed $seed")
            }
        }
    }

    /**
     * A point put in a face with holes, sought from a triangle across a hole from it, as refinement seeks one from the
     * last triangle made: the walk stops at the hole, and the triangle holding the point is found among those about where
     * it stopped, not by testing every triangle from the first. Counted in triangles tested, never timed.
     */
    @Test
    fun aPointSoughtAcrossAHoleIsFoundNearWhereTheWalkStopped() {
        val random = Random(7)
        val holes = holes(4, 0.3) { 2.0 to 24 }
        val loops = listOf(outline(random, Vec2(0.0, 0.0), 60, 12.0, 14.0)) + holes
        val meshed = meshed(loops)
        val triangulation = meshed.triangulation
        repeat(2) {
            triangulation.live.forEach { index ->
                val corners = triangulation.triangle(index)?.map(triangulation.points::get) ?: return@forEach
                triangulation.insert(Vec2(corners.sumOf { it.x } / 3, corners.sumOf { it.y } / 3), index)
            }
        }
        val before = triangulation.searched
        var put = 0
        // Each point on the far side of the origin from the last, so each walk has a hole or the middle's bay to cross.
        repeat(POINTS) { k ->
            val angle = PI * k * 0.618
            val radius = HOLES_OUT + if (k % 2 == 0) 3.0 else -3.0
            if (triangulation.insert(Vec2(cos(angle), sin(angle)) * (if (k % 2 == 0) radius else -radius)) >= 0) put++
        }
        assertCovers(meshed, loops, "points sought across holes")
        val tested = triangulation.searched - before
        assertTrue(put > POINTS / 2, "$put points put in")
        assertTrue(tested <= POINTS * MOST_TESTED, "$tested triangles tested for $POINTS points among ${triangulation.live.size}")
    }

    @Test
    fun aGridOfPointsOnCommonCirclesIsCoveredOnce() {
        listOf(2, 5, 17, 40).forEach { side ->
            val corners = listOf(Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(1.0, 1.0), Vec2(0.0, 1.0)).map { it * side.toDouble() * 0.1 }
            val rim = corners.indices.flatMap { k ->
                List(side) { step -> corners[k] + (corners[(k + 1) % 4] - corners[k]) * (step.toDouble() / side) }
            }
            val inner = (1 until side).flatMap { i -> (1 until side).map { j -> Vec2(i * 0.1, j * 0.1) } }
            val meshed = meshed(listOf(rim), inner)
            assertCovers(meshed, listOf(rim), "a grid of $side")
            assertEquals(2 * side * side, meshed.triangulation.live.size, "a grid of $side: two triangles a square")
        }
    }

    /**
     * The triangles of an outline with round holes and a grid inside, where many points lie on common circles, are the
     * same whatever order the points come in: ties are broken by where the points lie, never by when they came, so a
     * region triangulated again is triangulated as the whole was.
     */
    @Test
    fun theSamePointsInAnyOrderGiveTheSameTriangles() {
        val square = listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 4.0), Vec2(0.0, 4.0))
        val rim = square.indices.flatMap { k -> List(8) { step -> square[k] + (square[(k + 1) % 4] - square[k]) * (step / 8.0) } }
        val centres = listOf(Vec2(1.0, 1.0), Vec2(3.0, 1.0), Vec2(1.0, 3.0), Vec2(3.0, 3.0))
        val holes = centres.map { circle(it, 0.4, 16).asReversed() }
        val grid = (1 until 8).flatMap { i -> (1 until 8).map { j -> Vec2(i * 0.5, j * 0.5) } }
            .filter { p -> centres.none { p.distanceTo(it) <= 0.6 } }
        val loops = listOf(rim) + holes
        val found = (0 until 6).map { seed ->
            val random = Random(seed)
            val order = loops.map { it.shuffled(random) }.shuffled(random).flatten() + grid.shuffled(random)
            val triangulation = Triangulation(order)
            loops.forEach { loop ->
                val run = loop.map(triangulation::insert)
                run.indices.forEach { triangulation.constrain(run[it], run[(it + 1) % run.size]) }
            }
            grid.forEach { triangulation.insert(it) }
            triangulation.removeOutside()
            triangulation.live.map { t -> triangulation.triangle(t)!!.map(triangulation.points::get).toSet() }.toSet()
        }
        found.drop(1).forEachIndexed { k, triangles -> assertEquals(found.first(), triangles, "order ${k + 1} against order 0") }
    }

    @Test
    fun aPointOutsideTheBoundaryOrAlreadyThereIsNotPutIn() {
        val square = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(0.0, 10.0))
        val meshed = meshed(listOf(square))
        val triangulation = meshed.triangulation
        val before = triangulation.made
        assertEquals(-1, triangulation.insert(Vec2(20.0, 5.0)), "a point outside")
        assertEquals(meshed.loops.single()[2], triangulation.insert(Vec2(10.0, 10.0)), "a corner again")
        assertEquals(before, triangulation.made, "no triangle is made")
        assertEquals(emptyList(), triangulation.liveFrom(before).toList())
        val middle = triangulation.insert(Vec2(5.0, 5.0))
        assertEquals(4, triangulation.live.size, "a point in the middle makes a triangle a side")
        assertEquals(4, triangulation.liveFrom(before).size)
        assertTrue(triangulation.live.all { middle in triangulation.triangle(it)!! })
    }

    private companion object {
        /** How far from the origin the holes' centres lie: clear of each other and of the outline. */
        const val HOLES_OUT = 5.0

        /** Points sought across holes, and the triangles tested for each at most, the walk apart. */
        const val POINTS = 200
        const val MOST_TESTED = 40L
    }
}
