package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.withEdges
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RuledDraftRefitTest {
    private val flat = 4.0
    private val floor = 2.0
    private val join = 4.54
    private val fall = tan(PI / 9)

    // One corner of a hexagon with a turned groove across it.
    private fun corner(): Body {
        val tip = 2 * flat / sqrt(3.0)
        val back = 3.6
        val wide = (tip - back) * sqrt(3.0)
        val outline = listOf(Vec2(-tip, 0.0), Vec2(-back, -wide), Vec2(-back, wide))
        val prism = Solids.extrude(Profile.polygon(outline), Frame(-Vec3.Y, Vec3.X, -Vec3.Z), 5.0, "corner").orThrow()
        val section = listOf(
            Vec2(3.0, 0.0),
            Vec2(6.0, 0.0),
            Vec2(6.0, floor + (6.0 - join) * fall),
            Vec2(join, floor),
            Vec2(3.0, floor + (join - 3.0) * fall),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.Z, Vec3.Y), axis, 2 * PI, "groove").orThrow()
        return Booleans.intersect(prism, ring).orThrow()
    }

    // Write the hyperbola as a rational quadratic using t = distance along the flat / (radius + flat).
    private fun section(edge: Edge, wall: Face): Edge {
        val normal = wall.normalAt(edge.midpoint)
        val along = normal cross Vec3.Y
        fun t(p: Vec3) = (p dot along) / (hypot(p.x, p.z) + flat)
        val a = t(edge.startVertex.position)
        val b = t(edge.endVertex.position)
        val weight = 1.0 - a * b
        val x = flat * (a + b) / weight
        val y = floor + fall * (flat * (1 + a * b) / weight - join)
        val middle = normal * flat + along * x + Vec3.Y * y
        val points = listOf(edge.startVertex.position, middle, edge.endVertex.position)
        val weights = listOf(1 - a * a, weight, 1 - b * b)
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points, weights)
        return Edge(curve, 0.0, 1.0, edge.startVertex, edge.endVertex)
    }

    @Test
    fun theEndOfADraftedConeFollowsItsRuling() {
        val raw = corner()
        val cone = raw.faces.single { it.surface is Cone && it.edges.size == 3 }
        val sides = cone.edges.mapNotNull { edge ->
            val other = raw.facesOn(edge).single { it !== cone }
            if (other.surface is Plane) edge to other else null
        }
        val curves = sides.associate { (edge, wall) -> edge to (section(edge, wall) to false) }
        val body = Body(raw.faces.map { it.withEdges(curves) })
        assertTrue(BodyCheck.findings(body).isEmpty())
        val side = sides.single { (edge, wall) -> wall.normalAt(edge.midpoint).z < 0.0 }.second
        val frame = (side.surface as Plane).frame
        val neutral = if (side.forward) frame else Frame(frame.origin, frame.x, -frame.y)
        val pick = setOf(cone.name)
        val angle = PI / 60
        fun full(factor: Double) = Shells.draft(body, pick, angle * factor, neutral).orThrow()
        val first = full(1.0)
        val proof = full(1.01)
        val expected = listOf(1.02, 1.03, 1.1, 1.5).associateWith(::full)
        val placed = assertNotNull(first.faceCalled(cone.name))
        assertTrue(placed.surface is BSplineSurface)
        val ruling = placed.edges.single { it.curve is Line }
        val end = first.facesOn(ruling).single { it !== placed }
        assertTrue(end.surface is Plane)
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, TracingWork.walkSteps, TracingWork.cells, Booleans.runs)
        fun counted(count: Int): List<Long> {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (2.0 * it), "far$it").faces }
            fun withOthers(stock: Body) = Body(stock.faces + others)
            val recipe = assertNotNull(FaceRefit.draft(withOthers(body), withOthers(first), pick, angle, neutral))
            assertTrue(recipe.agrees(angle * 1.01, withOthers(proof)))
            assertFalse(recipe.agrees(angle * 1.01, withOthers(expected.getValue(1.5))))
            return expected.flatMap { (factor, wanted) ->
                val before = work()
                val preview = assertNotNull(recipe.at(angle * factor))
                val delta = work().zip(before, Long::minus)
                assertTrue(delta.first() > 0L)
                assertEquals(listOf(0L, 0L), delta.takeLast(2))
                assertSame(others.last(), preview.faceCalled(others.last().name))
                val local = Body(preview.faces - others.toSet())
                assertEquals(wanted.faces.map { it.name }, local.faces.map { it.name })
                val wall = assertNotNull(local.faceCalled(end.name))
                assertTrue(wall.surface != end.surface)
                assertEquals(wanted.faceCalled(end.name)?.surface, wall.surface)
                assertTrue(BodyCheck.findings(local).isEmpty())
                assertEquals(wanted.properties.volume, local.properties.volume, Tolerance.DEFAULT.linear)
                delta
            }
        }
        assertEquals(counted(10), counted(1_000))
    }
}
