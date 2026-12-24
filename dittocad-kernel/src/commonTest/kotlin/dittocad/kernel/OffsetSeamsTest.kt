package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RimSlabs
import dittocad.kernel.construct.SharedWall
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.cutSmoothRegion
import dittocad.kernel.construct.offsetSeams
import dittocad.kernel.construct.openingSlab
import dittocad.kernel.construct.slab
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.holds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OffsetSeamsTest {
    private val left = FaceName("p.side0")
    private val right = FaceName("p.side1")
    private val profile = listOf(Vec2(-1.0, 0.0), Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(1.0, 1.0), Vec2(-1.0, 1.0))
    private val stock = Solids.extrude(Profile.polygon(profile), Frame.WORLD, 1.0, "p").orThrow()
    private val edge = Blends.edgesBetween(stock, left, right).single()
    private val distance = -0.5
    private val fit = Tolerance(linear = 0.0005)
    private val knots = List(4) { 0.0 } + List(4) { 1.0 }

    // The two patches have y = k x (1 - |x|) z (1 - z).
    private fun wall(name: FaceName, k: Double): Face {
        val sign = if (name == left) -1.0 else 1.0
        val net = List(4) { i ->
            List(4) { j ->
                val y = if (i in 1..2 && j in 1..2) sign * k / 9.0 else 0.0
                Vec3(sign * j / 3.0, y, (if (name == left) i else 3 - i) / 3.0)
            }
        }
        return Face(BSplineSurface(3, 3, knots, knots, net), true, stock.faceNamed(name)!!.loops, name)
    }

    private fun shifted(wall: Face, k: Double, error: Double): BSplineSurface {
        val base = wall.surface as BSplineSurface
        val net = base.net.mapIndexed { i, row ->
            val slope = if (i in 1..2) k / 3.0 else 0.0
            row.mapIndexed { j, p ->
                val x = slope * (1.0 - 2.0 * j / 3.0)
                val z = (if (j in 1..2) k / 3.0 else 0.0) * (1.0 - 2.0 * p.z)
                p + Vec3(x, -1.0, z) * distance + Vec3.Y * error
            }
        }
        return base.copy(net = net)
    }

    @Test
    fun aLooseTrimUsesTheHeightsOfTheOffsetSheets() {
        val nominal = wall(left, 0.0)
        val sheet = nominal.surface as BSplineSurface
        val shift = fit.linear / 2.0
        val raised = sheet.copy(net = sheet.net.map { row -> row.map { it + Vec3.Y * shift } })
        val patch = Face(raised, true, nominal.loops, left)
        val inward = 0.125
        val outward = 0.5
        val counts = listOf(10, 1000).map { size ->
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (3.0 * it), "other$it").faces }
            val group = Body(stock.faces.map { if (it.name == left) patch else it } + others)
            val picked = group.facesCalled(left)
            val slab = assertNotNull(picked.single().openingSlab(outward, -inward, fit))
            assertNear(inward + outward, checkedProperties(slab).volume)
            val ends = slab.vertices.map { it.position.y }
            assertNear(shift - outward, ends.min())
            assertNear(shift + inward, ends.max())
            picked.sumOf { it.edges.size } to slab.faces.size
        }
        assertEquals(listOf(4 to 6, 4 to 6), counts)
    }

    @Test
    fun onlyARegionAlongTheRimBuildsItsSlabInAdvance() {
        val faces = listOf(wall(left, 0.0), wall(right, 0.0))
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (3.0 * it), "other$it").faces }
            val group = Body(stock.faces.filterNot { it.name == left || it.name == right } + faces + others)
            val walls = group.facesCalled(right).toSet()
            val region = group.facesCalled(left) + walls
            var built = 0
            val slabs = RimSlabs(walls) {
                built++
                SharedWall(listOf(0, 1), it).slab(-distance, Tolerance(linear = LOOSEST_FIT * FIT_MARGIN))
            }
            val offRim = group.facesCalled(FaceName("p.top")) + group.facesCalled(FaceName("p.side2"))
            assertEquals(2, offRim.size)
            assertTrue(slabs.prepare(offRim))
            assertEquals(0, built)
            assertTrue(slabs.prepare(region))
            val tool = assertNotNull(slabs[region])
            assertSame(tool, slabs[region])
            assertNear(-2.0 * distance, checkedProperties(tool).volume)
            assertEquals(1, built)
        }
    }

    @Test
    fun twoSurvivingSplinesNeedOnlyOneFlushCut() {
        val faces = listOf(wall(left, 0.0), wall(right, 0.0))
        val tool = SharedWall(listOf(0, 1), faces)
        val loose = Tolerance(linear = LOOSEST_FIT * FIT_MARGIN)
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (3.0 * it), "other$it").faces }
            val group = Body(stock.faces.filterNot { it.name == left || it.name == right } + faces + others)
            var visited = 0
            val cuts = mutableListOf<Double>()
            val slab = cutSmoothRegion(faces, loose, -distance, { group.holds(it).also { visited++ } }) { shift ->
                cuts += shift
                tool.slab(-distance, loose)
            }
            assertEquals(1, visited)
            assertEquals(listOf(0.0), cuts)
            assertNear(-2.0 * distance, checkedProperties(assertNotNull(slab)).volume)
        }
    }

    @Test
    fun oppositeParametersGiveOneRailAcrossEverySpan() {
        val k = 0.04
        val a = wall(left, k)
        val b = wall(right, k)
        val exact = OffsetSurface(a.surface as BSplineSurface, distance)
        val estimate = shifted(b, k, fit.linear / 4.0)
        val uses = listOf(a to edge, b to edge)
        for (order in listOf(uses, uses.reversed())) {
            val result = offsetSeams(order, mapOf(a to exact, b to estimate), distance, fit)
            val fitted = assertIs<BSplineSurface>(result.surfaces[b])
            val rail = result.rails.getValue(edge)
            assertSame(exact, result.surfaces[a])
            assertTrue(rail.points.size > 4)
            for ((lo, hi) in rail.knots.distinct().zipWithNext()) {
                for (u in listOf(lo, (lo + hi) / 2.0, hi)) {
                    val p = rail.point(u)
                    val z = edge.curve.point(u).z
                    assertTrue(p.distanceTo(exact.point(Vec2(z, 0.0))) <= Tolerance.DEFAULT.linear)
                    assertTrue(p.distanceTo(fitted.point(Vec2(1.0 - z, 0.0))) <= Tolerance.DEFAULT.linear)
                }
            }
        }
    }

    @Test
    fun twoFittedWallsShareTheWholeCubicInEitherOrder() {
        val a = wall(left, 0.0)
        val b = wall(right, 0.0)
        val error = fit.linear / 4.0
        val first = shifted(a, 0.0, error)
        val second = shifted(b, 0.0, -error)
        val uses = listOf(a to edge, b to edge)
        for (order in listOf(uses, uses.reversed())) {
            val result = offsetSeams(order, mapOf(a to first, b to second), distance, fit)
            val curve = result.rails.getValue(edge)
            assertEquals(4, curve.points.size)
            val lo = assertIs<BSplineSurface>(result.surfaces[a])
            val hi = assertIs<BSplineSurface>(result.surfaces[b])
            for (p in curve.points) assertEquals(-distance, p.y, Tolerance.DEFAULT.linear)
            assertEquals(lo.net.map { it.first() }, hi.net.asReversed().map { it.first() })
            assertEquals(first.net.map { it.last() }, lo.net.map { it.last() })
            assertEquals(second.net.map { it.last() }, hi.net.map { it.last() })
        }
        val far = shifted(a, 0.0, fit.linear * 2.0)
        val separate = offsetSeams(uses, mapOf(a to far, b to second), distance, fit)
        assertTrue(separate.rails.isEmpty())
        assertSame(far, separate.surfaces[a])
        assertSame(second, separate.surfaces[b])
    }

    @Test
    fun onlyTheTwoIncidentWallsSupplyTheSeam() {
        val a = wall(left, 0.0)
        val b = wall(right, 0.0)
        val plane = Plane(Frame(Vec3.Y * -distance, Vec3.X, Vec3.Z))
        val estimate = shifted(b, 0.0, fit.linear / 4.0)
        for (count in listOf(10, 1000)) {
            val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val walls = mapOf(left to a, right to b)
            val body = Body(stock.faces.map { walls[it.name] ?: it } + distant)
            val incident = body.facesOn(edge)
            val uses = incident.flatMap { face -> face.edges.map { face to it } }
            val result = offsetSeams(uses, mapOf(a to plane, b to estimate), distance, fit)
            assertEquals(8, uses.size)
            assertEquals(1, result.rails.size)
            assertEquals(2, result.surfaces.size)
        }
    }

    @Test
    fun aPlaneSetsTheTrimButCannotPullADistantWallToIt() {
        val a = wall(left, 0.0)
        val b = wall(right, 0.0)
        val plane = Plane(Frame(Vec3.Y * -distance, Vec3.X, Vec3.Z))
        val uses = listOf(a to edge, b to edge)
        val estimate = shifted(b, 0.0, fit.linear / 4.0)
        val result = offsetSeams(uses, mapOf(a to plane, b to estimate), distance, fit)
        val rail = result.rails.getValue(edge)
        rail.points.forEach { assertEquals(-distance, it.y, Tolerance.DEFAULT.linear) }
        val distant = shifted(b, 0.0, fit.linear * 2.0)
        val separate = offsetSeams(uses, mapOf(a to plane, b to distant), distance, fit)
        assertTrue(separate.rails.isEmpty())
        assertSame(distant, separate.surfaces[b])
    }
}
