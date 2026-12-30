package dittocad.kernel.blend

import dittocad.kernel.assertNear
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.cylinder
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Output identity and scale checks for the remaining blend files: edgeUses, narrowFaces, beside, turnsAt,
 * tangentChains, RevolvedChamfer, Pinned, RoundChord, QuadraticRound, StripProjection, and HeldCorner.
 */
class BlendRestSpeedTest {
    private fun channelBlock(): Body {
        val base = box(6.0, 6.0, 4.0, Vec3.ZERO, "base")
        val groove = box(0.6, 8.0, 2.0, Vec3(2.7, -1.0, 2.0), "groove")
        return Booleans.subtract(base, groove).orThrow()
    }

    private fun roundedPlate(): Body {
        val outline = ProfileLoop.Path(
            Vec2(2.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.ArcTo(Vec2(10.0, 2.0), Vec2(8.0, 2.0), true),
                Segment.LineTo(Vec2(10.0, 6.0)),
                Segment.ArcTo(Vec2(8.0, 8.0), Vec2(8.0, 6.0), true),
                Segment.LineTo(Vec2(2.0, 8.0)),
                Segment.ArcTo(Vec2(0.0, 6.0), Vec2(2.0, 6.0), true),
                Segment.LineTo(Vec2(0.0, 2.0)),
                Segment.ArcTo(Vec2(2.0, 0.0), Vec2(2.0, 2.0), true),
            ),
        )
        return Solids.extrude(Profile(outline), Frame.WORLD, 3.0, "plate").orThrow()
    }

    private fun withUnrelatedBoxes(part: Body, count: Int): Body {
        val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3(40.0 + 2.0 * i, 0.0, 0.0), "other$i") }
        return Body(part.faces + others.flatMap { it.faces })
    }

    @Test
    fun edgeUsesAndNarrowFacesMatchAcrossTenAndThousandUnrelatedFaces() {
        val channel = channelBlock()
        val concave = channel.edges.filter { edge ->
            val m = edge.midpoint
            abs(m.z - 2.0) < 1e-6 && m.x in 2.6..3.4 && m.y in 2.5..3.5
        }
        assertEquals(2, concave.size)
        val small = withUnrelatedBoxes(channel, 2)
        val large = withUnrelatedBoxes(channel, 170)
        for (edge in concave) {
            assertEquals(small.usesOf[edge].orEmpty(), small.edgeUses(edge))
            assertEquals(large.edgeUses(edge), small.edgeUses(edge))
        }
        val narrowSmall = narrowFaces(small, concave, 0.5, Tolerance.DEFAULT)
        val narrowLarge = narrowFaces(large, concave, 0.5, Tolerance.DEFAULT)
        assertEquals(1, narrowSmall.size)
        assertEquals(narrowSmall, narrowLarge)
        val strip = narrowSmall.single()
        assertEquals(beside(small, strip, concave), beside(large, strip, concave))
        assertEquals(2, beside(large, strip, concave).size)
    }

    @Test
    fun turnsAtAndTangentChainsMatchAcrossUnrelatedFaces() {
        val plate = roundedPlate()
        val top = plate.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val seed = top.loops.single().coedges.first().edge
        val corner = seed.startVertex
        val small = withUnrelatedBoxes(plate, 2)
        val large = withUnrelatedBoxes(plate, 170)
        val turnsSmall = small.turnsAt(corner)
        val turnsLarge = large.turnsAt(corner)
        assertEquals(3, turnsSmall.size)
        assertEquals(
            turnsSmall.map { Triple(it.face, it.arriving, it.leaving) },
            turnsLarge.map { Triple(it.face, it.arriving, it.leaving) },
        )
        val chainSmall = tangentChains(small, listOf(seed))
        val chainLarge = tangentChains(large, listOf(seed))
        assertEquals(8, chainSmall.size)
        assertEquals(chainSmall, chainLarge)
        assertEquals(small.turnsOut(seed), large.turnsOut(seed))
    }

    @Test
    fun revolvedChamferCarriesUnrelatedFacesCleanly() {
        val lower = cylinder(5.0, 4.0, Frame.WORLD, "lower")
        val upper = cylinder(4.5, 4.0, Frame(Vec3(0.0, 0.0, 4.0), Vec3.X, Vec3.Y), "upper")
        val stepped = Booleans.union(lower, upper).orThrow()
        val rim = stepped.edges.single { edge ->
            val circle = edge.curve as? Circle
            circle != null && abs(circle.radius - 5.0) < 1e-6 && abs(circle.frame.origin.z - 4.0) < 1e-6
        }
        val small = withUnrelatedBoxes(stepped, 2)
        val large = withUnrelatedBoxes(stepped, 30)
        val madeSmall = assertNotNull(RevolvedChamfer.of(small, rim, 0.8, "rev", Tolerance.DEFAULT))
        val madeLarge = assertNotNull(RevolvedChamfer.of(large, rim, 0.8, "rev", Tolerance.DEFAULT))
        assertEquals(emptyList(), BodyCheck.findings(madeSmall), "revolved chamfer on small body is sound")
        assertEquals(emptyList(), BodyCheck.findings(madeLarge), "revolved chamfer on large body is sound")
        assertEquals(madeSmall.faces.size + (30 - 2) * 6, madeLarge.faces.size)
    }

    @Test
    fun pinnedAndRoundChordAndQuadraticRoundAndStripProjectionPreserveExactGeometry() {
        val tol = Tolerance.DEFAULT
        val cyl = cylinder(2.0, 10.0, Frame.WORLD, "cyl")
        val xAxis = Vec3(sqrt(3.0) / 2.0, 0.0, -0.5)
        val cutOrigin = Vec3(0.0, 0.0, 5.0) - xAxis * 10.0 - Vec3.Y * 10.0
        val slanted = Booleans.subtract(cyl, Solids.box(Vec3(20.0, 20.0, 20.0), "cut", Frame(cutOrigin, xAxis, Vec3.Y)).orThrow()).orThrow()
        val half = Booleans.intersect(slanted, box(10.0, 10.0, 20.0, Vec3(0.0, -5.0, -2.0), "half")).orThrow()
        val arc = half.edges.single { edge ->
            !edge.isClosed && half.facesOn(edge).any { it.surface is Cylinder } &&
                half.facesOn(edge).any { f -> f.surface is Plane && abs(f.normalAt(edge.midpoint).z) in 0.2..0.95 }
        }
        val pinned = assertNotNull(Pinned.of(arc, half.edgeUses(arc), Section.Round(2.0), tol))
        val topFace = half.facesOn(arc).single { it.surface is Plane }
        assertNear(2.0, abs(topFace.surface.signedDistance(pinned.centre)), relative = 1e-6, what = "pinned centre distance:")

        val plane = Plane(Frame.WORLD)
        val shared = Vertex(Vec3(5.0, 0.0, 0.0))
        val bigCircle = Circle(Frame.WORLD, 5.0)
        val smallCircle = Circle(Frame(Vec3(3.0, 0.0, 0.0), Vec3.X, Vec3.Y), 2.0)
        val bigEdge = Edge(bigCircle, 0.0, PI / 3, shared, Vertex(bigCircle.point(PI / 3)))
        val smallEdge = Edge(smallCircle, 0.0, PI / 3, shared, Vertex(smallCircle.point(PI / 3)))
        val chordA = RoundChord(bigEdge, Vec2(5.0, 0.0) to plane.parameters(bigEdge.endVertex.position), 8)
        val chordB = RoundChord(smallEdge, Vec2(5.0, 0.0) to plane.parameters(smallEdge.endVertex.position), 8)
        assertTrue(arcsApart(chordA, chordB, plane, tol))

        val curve = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(5.0, 0.5, 0.0), Vec3(10.0, 0.0, 0.0)),
        )
        val surface = assertNotNull(QuadraticRound(Vec3.Z, 2.0, 0.5, 1.0, tol).surface(curve))
        assertNear(0.5, surface.point(Vec2(0.5, 1.0)).z, relative = 1e-6, what = "quadratic round top height:")

        val projection = StripProjection(Vec3.ZERO, Vec3.X, tol)
        for (count in listOf(10, 1000)) {
            val boxes = List(count) { i -> (i * 4.0) to (i * 4.0 + 2.0) }
            val selected = setOf(count / 2)
            val spans = projection.spaces(boxes, boxes.indices.toList(), selected) { boxes[it] }
            val middle = spans.getValue(count / 2)
            assertNear(count / 2 * 4.0, middle.from)
            assertNear(1.0, middle.before)
            assertNear(1.0, middle.after)
        }
    }
}
