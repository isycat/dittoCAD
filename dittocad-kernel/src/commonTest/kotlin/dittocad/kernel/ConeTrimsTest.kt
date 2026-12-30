package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetKeptEvaluations
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.refitConeTrims
import dittocad.kernel.topology.withEdges
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun tooth(count: Int, colliding: Boolean = false): Pair<Body, BSplineSurface> {
    val profile = Profile.polygon(listOf(Vec2(2.0, 0.0), Vec2(6.0, 0.0), Vec2(4.0, 4.0), Vec2(2.0, 4.0)))
    val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    val part = Solids.revolve(profile, Frame.WORLD, axis, PI / 2, "tooth").orThrow()
    val cone = part.faces.single { it.surface is Cone }
    val straight = cone.edges.first { it.curve is Line }
    val side = part.facesOn(straight).single { it !== cone }
    val frame = (side.surface as Plane).frame
    val knots = listOf(0.0, 0.0, 1.0, 1.0)
    val span = listOf(-10.0, 10.0)
    val surface = BSplineSurface(1, 1, knots, knots, span.map { u -> span.map { v -> frame.origin + frame.x * u + frame.y * v } })
    val sheet = if (colliding) withCompetingOwner(surface) else surface
    val start = straight.startVertex
    val end = straight.endVertex
    val points = listOf(start.position, straight.midpoint + frame.z * 0.006, end.position)
    val loose = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points)
    val edge = Edge(loose, 0.0, 1.0, start, end)
    val faces = part.faces.map {
        val face = if (it === side) Face(sheet, side.forward, side.loops, side.name) else it
        face.withEdges(mapOf(straight to (edge to false)))
    }
    val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * i), "remote$i") }
    return Body(faces + others.flatMap { it.faces }) to sheet
}

class ConeTrimsTest {
    private val fit = Tolerance.DEFAULT
    private val crossing: Body get() = box(16.0, 16.0, 16.0, Vec3(0.0, -8.0, -8.0))

    @Test
    fun aLooseFlankIsLaidOnItsConeBetweenTheSameCorners() {
        val (body, _) = tooth(0)
        val old = body.edges.single { it.curve is BSplineCurve }
        val laid = body.refitConeTrims(crossing, fit)
        val edge = laid.edges.single { it.curve is IntersectionCurve }
        assertEquals(setOf(old.startVertex, old.endVertex), setOf(edge.startVertex, edge.endVertex))
        assertTrue(laid.fit <= fit.linear)
        assertTrue(body.fit > fit.linear)
        assertTrue(BodyCheck.findings(laid).isEmpty())
        val frustum = PI * 4 * (36 + 24 + 16) / 3
        val bore = PI * 4 * 4
        assertEquals((frustum - bore) / 4, MassProperties.of(laid).volume, fit.linear)
    }

    @Test
    fun aBoxEnclosingTheToothWithoutCrossingItLeavesTheTrimAlone() {
        val (body, _) = tooth(0)
        val outside = box(16.0, 16.0, 16.0, Vec3(-8.0, -8.0, -8.0))
        assertSame(body, body.refitConeTrims(outside, fit))
    }

    @Test
    fun aCutAcrossALooseFlankMeetsBothSurfacesAtTheSameVertex() {
        sameFlankWork { body, sheet ->
            val tool = box(16.0, 16.0, 16.0, Vec3(-8.0, 2.0, -8.0))
            val before = sheet.evaluations
            val result = Booleans.intersect(body, tool, split = Tasks.ONE_BY_ONE, near = null, going = { true })
            val hit = requireNotNull(result).orThrow()
            val evaluations = sheet.evaluations - before
            assertTrue(hit.fit <= fit.linear)
            assertTrue(BodyCheck.findings(hit).isEmpty())
            val frustum = PI * 2 * (25 + 20 + 16) / 3
            val bore = PI * 2 * 4
            assertEquals((frustum - bore) / 4, MassProperties.of(hit).volume, fit.linear)
            evaluations
        }
    }

    @Test
    fun unrelatedSolidsAddNoFlankEvaluations() {
        sameFlankWork { body, sheet ->
            val tool = crossing
            val before = sheet.evaluations
            val result = body.refitConeTrims(tool, fit)
            val evaluations = sheet.evaluations - before
            assertTrue(result.fit <= fit.linear)
            evaluations
        }
    }

    private fun sameFlankWork(work: (Body, BSplineSurface) -> Long) {
        fun counts(count: Int, colliding: Boolean): Pair<Long, Long> {
            forgetLately()
            val (body, sheet) = tooth(count, colliding)
            assertTrue(body.fit > fit.linear)
            val cold = work(body, sheet)
            val warm = work(body, sheet)
            assertTrue(cold > 0)
            assertTrue(warm > 0)
            return cold to warm
        }
        try {
            val expected = counts(10, false)
            assertEquals(expected, counts(1_000, false))
            assertEquals(expected, counts(10, true))
            assertEquals(expected, counts(1_000, true))
        } finally {
            forgetLately()
        }
    }
}

private fun withCompetingOwner(surface: BSplineSurface): BSplineSurface {
    val uv = Vec2(0.5, 0.5)
    val sheets = List(2 * Int.SIZE_BITS + 1) { surface.copy() }
    // At the first eviction, the last sheet and the one it displaced share a set.
    return sheets.indices.firstNotNullOf { index ->
        forgetKeptEvaluations()
        val prefix = sheets.subList(0, index + 1)
        prefix.forEach { it.point(uv) }
        prefix.firstOrNull { sheet ->
            val before = sheet.evaluations
            sheet.point(uv)
            sheet.evaluations != before
        }?.also {
            forgetKeptEvaluations()
            prefix.last().point(uv)
        }
    }
}
