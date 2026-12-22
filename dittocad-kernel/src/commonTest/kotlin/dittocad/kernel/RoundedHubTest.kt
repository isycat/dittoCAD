package dittocad.kernel

import dittocad.kernel.construct.RoundedHub
import dittocad.kernel.construct.continuedRail
import dittocad.kernel.construct.withPath
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoundedHubTest {
    private val wall = Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z))
    private val cap = Plane(Frame.WORLD)
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private fun patch(last: Double): BSplineSurface {
        val net = listOf(-1.0, -2.0, last).mapIndexed { i, z ->
            val y = i / 2.0
            listOf(Vec3(1.0, y, z), Vec3(0.0, y, z - 1), Vec3(0.0, y, z))
        }
        return BSplineSurface(2, 2, knots, knots, net)
    }

    @Test
    fun aContinuedRailReachesTheCapAndStaysTangentToTheWall() {
        val patch = patch(-2.0)
        val reversed = patch.copy(net = patch.net.asReversed().map { it.asReversed() })
        listOf(patch to 1.0, reversed to 0.0).forEach { (old, v) ->
            val wide = assertNotNull(old.continuedRail(wall, cap))
            val rail = wide.rail
            val parameter = curveSurfaceContact(rail, rail.from, rail.to, cap, Tolerance.DEFAULT).parameters.single()
            assertNear(Vec3(0.0, 1 - sqrt(2.0), 0.0), rail.point(parameter))
            assertNear(rail.point(parameter), wide.surface.point(Vec2(parameter, v)))
            assertNear(Vec3.X, wide.surface.normal(Vec2(parameter, v)))
            val inside = Vec2(0.3, 0.4)
            assertNear(old.point(inside), wide.surface.point(inside))
        }
    }

    @Test
    fun aWeightedRailContinuesInHomogeneousCoordinates() {
        val old = patch(-2.0).copy(weights = listOf(1.0, 1.0, 0.5).map { weight -> List(3) { weight } })
        val wide = assertNotNull(old.continuedRail(wall, cap))
        val root = (1 - sqrt(3.0)) / 2
        val point = wide.rail.point(root)
        assertNear(point, wide.surface.point(Vec2(root, 1.0)))
        assertNear(Vec3(0.0, point.y, 0.0), point)
        val inside = Vec2(0.3, 0.4)
        assertNear(old.point(inside), wide.surface.point(inside))
    }

    @Test
    fun aPoleInAnotherColumnPreventsContinuingThePatch() {
        val old = patch(-2.0).copy(weights = listOf(1.0, 4.0, 1.0).map { listOf(it, 1.0, 1.0) })
        assertNull(old.continuedRail(wall, cap))
    }

    @Test
    fun aTangentPointingBeyondTheReachOfTheCurveCannotSetTheNewBoundary() {
        assertNull(patch(-5.0).continuedRail(wall, cap))
    }

    @Test
    fun aPathAcrossTheStartOfALoopKeepsItsWinding() {
        val loop = box(2.0, 2.0, 2.0, Vec3.ZERO, "block").faces.first().loops.single()
        val first = loop.coedges.first()
        val last = loop.coedges.last()
        val from = first.endVertex
        val to = last.startVertex
        val delta = to.position - from.position
        val diagonal = Edge(Line(from.position, delta.normalized()), 0.0, delta.length, from, to)
        val remove = setOf(first.edge, last.edge)
        val cut = assertNotNull(loop.withPath(remove, listOf(Coedge(diagonal, true))))
        assertEquals(loop.coedges.drop(1).dropLast(1) + Coedge(diagonal, false), cut.coedges)
        assertNull(loop.withPath(setOf(first.edge), listOf(Coedge(diagonal, true))))
    }

    @Test
    fun rulingOutAnUnrelatedCornerReadsOnlyTheSelectedOutline() {
        val block = box(2.0, 2.0, 2.0, Vec3.ZERO, "block")
        val end = block.faces.single { it.normalAt(Vec3.ZERO).z > 0.0 }
        listOf(10, 1000).forEach { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(block.faces + far)
            var seen = 0
            val blade = RoundedHub(model, end) { edge ->
                assertTrue(edge in end.edges)
                seen++
                model.facesOn(edge)
            }
            assertNull(blade.moved(Vec3.Z))
            assertEquals(end.edges.size, seen)
        }
    }
}
