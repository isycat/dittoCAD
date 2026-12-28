package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.tangentPatch
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.reversedV
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TangentRailTest {
    private val plane = Plane(Frame.WORLD)
    private val fit = Tolerance.DEFAULT
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private fun patch(): BSplineSurface {
        val quarter = BSplineCurve(2, knots, listOf(Vec3.Y + Vec3.Z, Vec3.Y, Vec3.ZERO), listOf(1.0, sqrt(0.5), 1.0))
        val crop = quarter.between(0.0, 0.75)
        val rows = listOf(crop.points, crop.points.map { it + Vec3.X })
        return BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), crop.knots, rows, List(rows.size) { assertNotNull(crop.weights) })
    }

    @Test
    fun bothParameterDirectionsRecoverTheSameTangentLine() {
        val end = patch()
        listOf(end, end.reversedV()).forEach { old ->
            val (surface, rail) = assertNotNull(tangentPatch(old, plane, fit))
            listOf(0.0, 0.5, 1.0).forEach { u ->
                assertTrue(rail.point(u).distanceTo(Vec3.X * u) <= fit.linear)
                val p = Vec2(u, 0.375)
                assertTrue(surface.point(p).distanceTo(old.point(p)) <= fit.linear)
            }
        }
    }

    @Test
    fun aPlaneCrossingThePatchOrMissingOneEndIsNotARail() {
        val end = patch()
        val raised = end.net.last().map { it + Vec3.Z }
        assertNull(tangentPatch(end.copy(net = listOf(end.net.first(), raised)), plane, fit))
        val across = Plane(Frame(Vec3.Z * 0.5, Vec3.X, Vec3.Y))
        assertNull(tangentPatch(end, across, fit))
    }

    private fun checks(count: Int): Long {
        val block = box(10.0, 10.0, 10.0)
        val edge = block.edges.single { it.midpoint == Vec3(5.0, 0.0, 10.0) }
        val rounded = Blends.fillet(block, listOf(edge), 1.0, "round").orThrow()
        val pick = rounded.faces.single { it.name.value.startsWith("round") }.name
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(rounded.faces + others.flatMap { it.faces })
        val before = MoveWork.railNeighbours
        val made = Rounds.remove(body, setOf(pick)).orThrow()
        val work = MoveWork.railNeighbours - before
        assertEquals(block.faces.size + count * 6, made.faces.size)
        assertNear(block.properties.volume + count, made.properties.volume)
        return work
    }

    @Test
    fun onlyNeighboursOfRemovedFacesAreConsidered() {
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
