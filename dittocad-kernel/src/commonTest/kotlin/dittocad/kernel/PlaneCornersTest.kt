package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.PlaneCorners
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlaneCornersTest {
    private val precision = Tolerance.DEFAULT
    private val wall = 0.5
    private val blank = box(8.0, 8.0, 8.0)
    private val pocket = box(4.0, 4.0, 5.0, Vec3(2.0, 2.0, 4.0), "pocket")
    private val stock = Booleans.subtract(blank, pocket, precision).orThrow()

    @Test
    fun everyPointOfTheCavityClearsTheFloorAndSidesOfTheSocket() {
        val result = Shells.shell(stock, wall, emptySet(), "shell").orThrow()
        val cavity = result.shells.single { shell -> shell.all { it.bounds.minZ > precision.linear } }
        // For axis-aligned walls a gap between the boxes bounds the distance over the entire pair of faces; a ring's box
        // covers what it runs round as well, so its edges stand for it.
        cavity.forEach { inner ->
            val boxes = if (inner.loops.size == 1) listOf(inner.bounds) else inner.edges.map { it.bounds }
            stock.faces.forEach { outer ->
                assertTrue(boxes.none { it.overlaps(outer.bounds, wall - precision.linear) }, "${inner.name} reaches ${outer.name}")
            }
        }
        val removed = 7.0 * 7.0 * 7.0 - 5.0 * 5.0 * 4.0
        assertNear(removed, stock.properties.volume - checkedProperties(result).volume)
    }

    private fun socket(width: Double): Body = socket(1.0 to 1.0, 2.0 to width)

    private fun socket(low: Pair<Double, Double>, top: Pair<Double, Double>): Body {
        fun end(z: Double, x: Double, y: Double): LoftSection {
            val shape = Profile.polygon(listOf(Vec2(-x, -y), Vec2(x, -y), Vec2(x, y), Vec2(-x, y)))
            return LoftSection.Planar(shape, Frame(Vec3(4.0, 4.0, z), Vec3.X, Vec3.Y))
        }
        val tool = Solids.loft(listOf(end(4.0, low.first, low.second), end(9.0, top.first, top.second)), "socket").orThrow()
        return Booleans.subtract(blank, tool, precision).orThrow()
    }

    @Test
    fun twoDraftedWallsEndOnEachOtherAtAnOpenFloor() {
        val part = socket(2.5)
        val floor = part.faces.single { it.edges.all { edge -> abs(edge.midpoint.z - 4.0) <= precision.linear } }
        val slabs = FaceSlabs(wall, precision)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            val corners = PlaneCorners(wall, precision, group)
            var seen = 0
            val joins = corners.joins(part.faces, setOf(floor.name), slabs) { edge ->
                group.edgesMeeting(edge.bounds, precision.linear).also { seen += it.size }
            }
            val point = Vec3(5.25, 5.0 + wall / 3.0, 3.95)
            val join = assertNotNull(joins).single { it.locate(point, precision) == Containment.BOUNDARY }
            checkedProperties(join)
            assertEquals(Containment.INSIDE, join.locate(point + Vec3.Z * 0.025, precision))
            assertEquals(Containment.OUTSIDE, join.locate(point - Vec3.Z * 0.025, precision))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aDraftedSocketReachesTheIntersectionOfAllThreeOffsetPlanes() {
        val part = socket(2.0)
        val slabs = FaceSlabs(wall, precision)
        val slope = 1.0 / 5.0
        val reach = wall * (sqrt(1.0 + slope * slope) - slope)
        val corner = Vec3(5.0, 5.0, 4.0)
        val delta = Vec3(reach, reach, -wall)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            val corners = PlaneCorners(wall, precision, group)
            var seen = 0
            val joins = corners.joins(part.faces, emptySet(), slabs) { edge ->
                group.edgesMeeting(edge.bounds, precision.linear).also { seen += it.size }
            }
            val fills = assertNotNull(joins)
            assertEquals(12, fills.size)
            val cell = fills.single { it.locate(corner + delta * 0.5, precision) == Containment.INSIDE }
            assertNear(wall * wall * wall * (1.0 + slope * slope), checkedProperties(cell).volume)
            assertEquals(Containment.BOUNDARY, cell.locate(corner + delta, precision))
            assertEquals(Containment.OUTSIDE, cell.locate(corner + delta * 1.1, precision))
            seen
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aTrimmedFloorStillNeedsTheCornerUnderTheSocketWall() {
        val remaining = box(1.0, 2.0, 1.0, Vec3(1.0, 3.0, 2.75), "inside")
        val corners = PlaneCorners(wall, precision, stock)
        val slabs = FaceSlabs(wall, precision)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(remaining.faces + others)
            var seen = 0
            val joins = corners.joins(stock.faces, emptySet(), slabs) { edge ->
                group.edgesMeeting(edge.bounds, wall + precision.linear).also { seen += it.size }
            }
            val join = assertNotNull(joins).single()
            assertEquals(Containment.INSIDE, join.locate(Vec3(1.75, 4.0, 3.75), precision))
            assertEquals(Containment.OUTSIDE, join.locate(Vec3(1.25, 4.0, 3.75), precision))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aCornerUnderLeaningWallsIsFilledWhereTheHollowStillReachesIt() {
        val part = socket(2.0 to 2.0, 1.0 to 1.0)
        val corners = PlaneCorners(wall, precision, part)
        val at = part.edges.flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position.distanceTo(Vec3(6.0, 6.0, 4.0)) < wall }
        val upright = part.edgesEnding(at).single { abs(it.startVertex.position.z - it.endVertex.position.z) > wall }
        fun joins(entered: Boolean) = corners.joins(part.faces, emptySet(), FaceSlabs(wall, precision), { entered }) { edge ->
            if (edge === upright) part.edgesEnding(at) else emptyList()
        }
        assertEquals(1, assertNotNull(joins(false)).size)
        val made = assertNotNull(joins(true))
        assertEquals(4, made.size)
        // Three slabs meet in a cell of the thickness cubed over the triple product of their normals.
        val lean = 0.2
        val cell = wall * wall * wall * (1.0 + lean * lean)
        assertEquals(1, made.count { abs(checkedProperties(it).volume - cell) <= precision.linear })
        val overFloor = Vec3(6.2, 6.2, 4.04)
        assertTrue(made.any { it.locate(overFloor, precision) == Containment.INSIDE })
    }

    @Test
    fun theFourSidesAndFourFloorEdgesReadOnlyTheirNeighbours() {
        val corners = PlaneCorners(wall, precision, stock)
        val slabs = FaceSlabs(wall, precision)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(stock.faces + others)
            var seen = 0
            val joins = corners.joins(stock.faces, emptySet(), slabs) { edge ->
                group.edgesMeeting(edge.bounds, precision.linear).also { seen += it.size }
            }
            assertEquals(8, assertNotNull(joins).size)
            seen
        }
        assertEquals(counts.first(), counts.last())
    }
}
