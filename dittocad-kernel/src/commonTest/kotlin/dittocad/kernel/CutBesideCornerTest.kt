package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.meeting
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CutBesideCornerTest {
    private val width = 10.0
    private val high = 4.0
    private val gap = 1.1e-3
    private val stray = 6e-4

    private fun stock(distant: Int): Body {
        val plate = box(width, width, high)
        val loose = box(width, width, high, Vec3.X * (2 * width), "loose")
        val top = loose.facesAnswering(FaceName("loose.top")).single()
        val frame = (top.surface as Plane).frame
        val shifted = Plane(frame.copy(origin = frame.origin + Vec3.Z * stray))
        val raised = Face(shifted, top.forward, top.loops, top.name, top.origins)
        val others = (1..distant).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (width * (it + 3)), "far$it").faces }
        return Body(plate.faces + loose.faces.map { if (it === top) raised else it } + others)
    }

    private fun cut(stock: Body, tool: Body): Body {
        assertTrue(gap > LOOSEST_FIT && gap < Tolerance.DEFAULT.meeting(stock, tool).linear)
        val result = Booleans.subtract(stock, tool).orThrow()
        val findings = BodyCheck.findingsSince(result, listOf(stock, tool), Tolerance.DEFAULT)
        assertTrue(findings.isEmpty(), findings.toString())
        return result
    }

    /** A round as wide as nearly the whole of a narrow stroke's end reaches the far side just off its corner. */
    @Test
    fun aRoundReachingTheFarSideBesideItsCornerEndsWhereItCrossesIt() {
        val radius = 0.5
        val stroke = box(0.467, 3.0, 0.1)
        val loose = stock(1).shells.first { shell -> shell.any { it.name == FaceName("loose.top") } }
        val body = Body(stroke.faces + loose)
        val edge = stroke.edges.single { it.midpoint.distanceTo(Vec3(0.467, 0.0, 0.05)) <= Tolerance.DEFAULT.linear }
        // How far up the far side the round crosses it: under the file's fit, which took the crossing for the corner.
        val across = radius - sqrt(radius * radius - (radius - 0.467) * (radius - 0.467))
        assertTrue(across > 1e-3 && across < Tolerance.DEFAULT.meeting(body).linear)
        val made = Blends.fillet(body, listOf(edge), radius, "round").orThrow()
        val findings = BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT)
        assertTrue(findings.isEmpty(), findings.toString())
        val ends = made.faces.single { it.name.value.startsWith("round[") }.edges.flatMap { listOf(it.startVertex, it.endVertex) }
        assertNear(across, ends.filter { it.position.x < 0.2 }.maxOf { it.position.y })
        assertNear(0.0, ends.minOf { it.position.x })
    }

    @Test
    fun aPlaneCrossingTheSideKeepsTheStripUpToTheCorner() {
        val normal = Vec3(4.0, 0.0, 3.0).normalized()
        val at = Vec3.Z * high - normal * gap
        val base = Frame.fromZ(at, -normal, Vec3.Y)
        val frame = base.copy(origin = at - (base.x + base.y) * width)
        val tool = Solids.box(Vec3(3 * width, 3 * width, width), "wedge", frame).orThrow()
        val counts = listOf(10, 1_000).map { distant ->
            val block = stock(distant)
            val before = BooleanWork.pairs
            val result = cut(block, tool)
            val rim = result.facesAnswering(FaceName("wedge.bottom")).single().edges
            val highest = rim.maxOf { maxOf(it.startVertex.position.z, it.endVertex.position.z) }
            assertNear(high - gap / normal.z, highest)
            BooleanWork.pairs - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aPlaneCutNearerThanTheFileFitKeepsBothEndsOnThePlane() {
        val normal = Vec3(4.0, 0.0, 3.0).normalized()
        val at = Vec3.Z * high - normal * stray
        val base = Frame.fromZ(at, -normal, Vec3.Y)
        val frame = base.copy(origin = at - (base.x + base.y) * width)
        val tool = Solids.box(Vec3(3 * width, 3 * width, width), "wedge", frame).orThrow()
        val counts = listOf(10, 1_000).map { distant ->
            val block = stock(distant)
            val before = BooleanWork.pairs
            val result = cut(block, tool)
            val rim = result.facesAnswering(FaceName("wedge.bottom")).single().edges
            val highest = rim.maxOf { maxOf(it.startVertex.position.z, it.endVertex.position.z) }
            assertNear(high - stray / normal.z, highest)
            BooleanWork.pairs - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aBoreCrossingTheSideKeepsTheStripUpToTheCorner() {
        val centre = Vec3(-4.0, 3.0, 0.0).normalized() * (1.0 + gap)
        val tool = cylinder(1.0, 3 * high, Frame(centre - Vec3.Z * high, Vec3.X, Vec3.Y), "bore")
        val counts = listOf(10, 1_000).map { distant ->
            val block = stock(distant)
            val before = BooleanWork.pairs
            val result = cut(block, tool)
            val rim = result.facesAnswering(FaceName("bore.side0")).flatMap { it.edges }
            val points = rim.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
            assertNear(centre.y - sqrt(1 - centre.x * centre.x), points.minOf(Vec3::y))
            BooleanWork.pairs - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
