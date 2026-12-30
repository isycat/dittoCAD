package dittocad.kernel.construct

import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConstructTailSpeedTest {
    @Test
    fun leaningWallsQueriesStayExactAcrossLargeUnrelatedBodies() {
        val small = bodyWithUnrelatedBoxes(10)
        val large = bodyWithUnrelatedBoxes(200)
        val smallTop = checkNotNull(small.faceNamed(FaceName("seed.${ExtrusionRoles.TOP}")))
        val largeTop = checkNotNull(large.faceNamed(FaceName("seed.${ExtrusionRoles.TOP}")))

        val smallWalls = LeaningWalls(small, 1.0, Tolerance.DEFAULT)
        val largeWalls = LeaningWalls(large, 1.0, Tolerance.DEFAULT)
        assertFalse(smallWalls.smooth(smallTop))
        assertFalse(largeWalls.smooth(largeTop))
        assertTrue(smallWalls.leaning(smallTop).isEmpty())
        assertTrue(largeWalls.leaning(largeTop).isEmpty())
    }

    @Test
    fun screwBuildsExactHelicalRailAndSurface() {
        val length = 20.0
        val turn = 4.0 * TWO_PI
        val rows = 80
        val radius = 5.0
        val screw = Screw(Transform.IDENTITY, Vec3.ZERO, Vec3(0.0, 0.0, 1.0), length, turn, rows)
        val start = Vertex(Vec3(radius, 0.0, 0.0))
        val end = Vertex(Vec3(radius, 0.0, length))
        val rail = screw.rail(start, end, Tolerance.DEFAULT)
        val curve = rail.curve as BSplineCurve
        assertEquals(rows * 3 + 1, curve.points.size)

        for (i in 0..24) {
            val t = i / 24.0
            val p = curve.point(t)
            val expected = Vec3(radius * cos(turn * t), radius * sin(turn * t), length * t)
            assertTrue(p.distanceTo(expected) <= 1e-3, "helix mismatch at t=$t: $p vs $expected")
        }

        val piece = ProfilePiece(Vec2(radius, 0.0), Vec2(radius + 1.0, 0.0), null, true, "flank", true)
        val surf = screw.surfaceOf(piece, Frame.WORLD, Tolerance.DEFAULT) as BSplineSurface
        assertEquals(2, surf.net.size)
        assertEquals(rows * 3 + 1, surf.net.first().size)
    }

    @Test
    fun rollEnvelopeHoldsWithReducedStationEvaluations() {
        val radius = 5.0
        val arc = conicArc(Vec3.ZERO, Vec3(radius, 0.0, 0.0), Vec3(0.0, radius, 0.0), 0.0, TWO_PI / 4.0)
        val patch = BSplineSurface(
            arc.degree,
            1,
            arc.knots,
            listOf(0.0, 0.0, 1.0, 1.0),
            arc.points.map { p -> listOf(p, p + Vec3(0.0, 0.0, 10.0)) },
            arc.weights?.map { w -> listOf(w, w) },
        )
        var posCalls = 0
        var tanCalls = 0
        val graph = RollGraph(
            origin = Vec3.ZERO,
            axis = Vec3(0.0, 0.0, 1.0),
            position = { t ->
                posCalls++
                Vec3(0.0, 0.0, t)
            },
            tangent = { _ ->
                tanCalls++
                Vec3(0.0, 0.0, 1.0)
            },
            acceleration = { _, _ -> 0.0 },
        )
        assertTrue(RollEnvelope(patch, radius, within = 0.01, graph = graph).holds())
        assertEquals(posCalls, tanCalls)
        assertTrue(posCalls > 0)
    }

    @Test
    fun strokeBoundaryAndBorderCoveredByMatchExactIntervals() {
        val a = WallStroke(Vec2(0.0, 0.0), Vec2(10.0, 0.0), 2.0)
        val b = WallStroke(Vec2(4.0, -3.0), Vec2(4.0, 3.0), 2.0)
        val border = Border(Traced.Line(Vec2(0.0, 2.0), Vec2(1.0, 0.0)), 10.0)
        val covered = border.coveredBy(b)
        assertEquals(3, covered.size)
        assertEquals(2.0, covered.first().start, 1e-9)
        assertEquals(6.0, covered.last().endInclusive, 1e-9)
        assertTrue(covered.zipWithNext().all { (prev, next) -> prev.endInclusive == next.start })

        val strokes = listOf(a, b)
        val arcs = StrokeBoundary(strokes, Tolerance.DEFAULT).outline()
        assertTrue(arcs.isNotEmpty())
    }

    @Test
    fun rulingSectionEvaluatesHeightOncePerControlPoint() {
        val patch = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0),
            listOf(
                listOf(Vec3(0.0, 0.0, 0.0), Vec3(2.0, 0.5, 0.0), Vec3(4.0, 0.5, 0.0), Vec3(6.0, 0.0, 0.0)),
                listOf(Vec3(0.0, 0.3, 5.0), Vec3(2.0, 0.8, 5.0), Vec3(4.0, 0.8, 5.0), Vec3(6.0, 0.3, 5.0)),
                listOf(Vec3(0.0, 0.0, 10.0), Vec3(2.0, 0.5, 10.0), Vec3(4.0, 0.5, 10.0), Vec3(6.0, 0.0, 10.0)),
            ),
        )
        val section = assertNotNull(RulingSection.from(patch, Vec3(0.0, 0.0, 0.0), Vec3(6.0, 0.0, 0.0), Tolerance.DEFAULT))
        var heightCalls = 0
        val h = { p: Vec3 ->
            heightCalls++
            p.z - 4.0
        }
        val curve = assertNotNull(section.section(Vec3(0.0, 0.0, 1.0), h))
        // 2 spans * (9 control-point heights + 7 projected control heights) = 32 calls (was 44 before deduplicating).
        assertTrue(heightCalls <= 36, "unexpected height calls: $heightCalls")
        for (i in 0..20) {
            val t = curve.from + (curve.to - curve.from) * i / 20.0
            assertTrue(abs(curve.point(t).z - 4.0) <= 1e-6)
        }
    }

    @Test
    fun stripsChainOfFindsExactChainOnPrism() {
        val prism = Solids.extrude(Profile.regularPolygon(10.0, 12), Frame.WORLD, 4.0, "prism").orFail()
        val side = checkNotNull(prism.faceNamed(FaceName("prism.${ExtrusionRoles.side(0, 0)}")))
        val chain = Strips.chainOf(prism, side)
        assertEquals(12, chain.size)
        val rails = Strips.railsOf(prism, chain)
        assertEquals(1, rails.size)
        assertEquals(24, rails.first().size)
    }

    private fun bodyWithUnrelatedBoxes(count: Int): Body {
        val seed = Solids.box(Vec3(4.0, 4.0, 4.0), "seed", Frame.WORLD).orFail()
        val faces = ArrayList<Face>(seed.faces.size + count * 6)
        faces.addAll(seed.faces)
        for (i in 0 until count) {
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i", Frame.WORLD.copy(origin = Vec3(10.0 + i * 3.0, 0.0, 0.0))).orFail()
            faces.addAll(box.faces)
        }
        return Body(faces)
    }
}
