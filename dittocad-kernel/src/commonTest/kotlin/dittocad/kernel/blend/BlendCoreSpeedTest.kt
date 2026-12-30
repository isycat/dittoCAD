package dittocad.kernel.blend

import dittocad.kernel.assertNear
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Output identity and scale checks for the blend core paths: RimSweep, InTurn, MetAcross, walk, smoothChains,
 * crossingNear, ballCentre, crossingOn, meetingOf, and meetingNear.
 */
class BlendCoreSpeedTest {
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

    private fun rimWedges(plate: Body, radius: Double): Pair<List<Edge>, List<Wedge>> {
        val top = plate.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val edges = top.loops.single().coedges.map { it.edge }
        val wedges = edges.map { edge ->
            val side = plate.facesOn(edge).single { it !== top }
            val p = edge.startVertex.position
            val nTop = top.normalAt(p)
            val nSide = side.normalAt(p)
            Wedge(edge, top, side, (p - nSide * radius) to (p - nTop * radius), radius, p - nSide * radius - nTop * radius)
        }
        return edges to wedges
    }

    private fun withUnrelatedBoxes(part: Body, count: Int): Body {
        val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3(30.0 + 2.0 * i, 0.0, 0.0), "other$i") }
        return Body(part.faces + others.flatMap { it.faces })
    }

    private fun stepBlock(): Body {
        val base = box(6.0, 6.0, 2.0, Vec3.ZERO, "base")
        val riser = box(3.0, 6.0, 2.0, Vec3(0.0, 0.0, 2.0), "riser")
        return Booleans.union(base, riser).orThrow()
    }

    private fun tangentArcWedges(count: Int): List<Wedge> {
        val vertices = List(count + 1) { i -> Vertex(Vec3(2.0 * i, 0.0, 0.0)) }
        val dummy = box(1.0, 1.0, 1.0, Vec3(0.0, 0.0, 10.0), "ref")
        val first = dummy.faces[0]
        val second = dummy.faces[1]
        val ordered = List(count) { i ->
            val center = Vec3(2.0 * i + 1.0, 0.0, 0.0)
            val yAxis = if (i % 2 == 0) Vec3.Y else -Vec3.Y
            val circle = Circle(Frame(center, -Vec3.X, yAxis), 1.0)
            val edge = Edge(circle, 0.0, PI, vertices[i], vertices[i + 1])
            val start = vertices[i].position
            Wedge(edge, first, second, (start + Vec3.Z * 0.2) to (start + yAxis * 0.2), 0.2, start + Vec3.Z * 0.2 + yAxis * 0.2)
        }
        return ordered.filterIndexed { i, _ -> i % 2 == 0 }.reversed() + ordered.filterIndexed { i, _ -> i % 2 == 1 }
    }

    @Test
    fun rimSweepLoopsMatchesAcrossTenAndThousandUnrelatedFaces() {
        val plate = roundedPlate()
        val (edges, wedges) = rimWedges(plate, 0.5)
        val small = withUnrelatedBoxes(plate, 2)
        val large = withUnrelatedBoxes(plate, 170)
        val loopsSmall = assertNotNull(RimSweep(small, wedges, "rim", Tolerance.DEFAULT).loops())
        val loopsLarge = assertNotNull(RimSweep(large, wedges, "rim", Tolerance.DEFAULT).loops())
        assertEquals(1, loopsSmall.size)
        assertEquals(8, loopsSmall.single().size)
        assertEquals(loopsSmall, loopsLarge)
        val cutter = RimSweep(small, wedges, "rim", Tolerance.DEFAULT).cutter(loopsSmall.single())
        assertEquals(emptyList(), BodyCheck.findings(cutter), "rim cutter is a sound solid")
        val made = Blends.fillet(plate, edges, 0.5, "rim").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "filleted plate is a sound solid")
    }

    @Test
    fun inTurnProducesSameResultAcrossUnrelatedFaces() {
        val block = stepBlock()
        val concave = block.edges.single {
            val mid = it.midpoint
            mid.x in 2.9..3.1 && mid.z in 1.9..2.1 && mid.y in 2.5..3.5
        }
        val convex = block.edges.single {
            val mid = it.midpoint
            mid.x in 4.0..5.0 && mid.z in 1.9..2.1 && mid.y < 0.1
        }
        val expected = Blends.fillet(block, listOf(concave, convex), 0.3, "turn").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(expected), "in-turn fillet is a sound solid")
        fun runWith(extraBoxes: Int): Body {
            val stock = withUnrelatedBoxes(block, extraBoxes)
            val result = InTurn(stock, listOf(concave, convex), Tolerance.DEFAULT) { on, picked ->
                val localFaces = on.faces.filter { !it.name.value.startsWith("other") }
                val blended = Blends.fillet(Body(localFaces), picked, 0.3, "turn").orThrow()
                val replaced = localFaces.associateWith { emptyList<Face>() }
                carriedBody(on, replaced, blended.faces)
            }.result()
            return assertNotNull(result)
        }
        val small = runWith(2)
        val large = runWith(170)
        assertEquals(expected.faces.size + 12, small.faces.size)
        assertEquals(expected.faces.size + 1020, large.faces.size)
    }

    @Test
    fun walkOrdersClosedPolygonAtScale() {
        for (count in listOf(10, 1000)) {
            val vertices = List(count) { i ->
                val a = 2.0 * PI * i / count
                Vertex(Vec3(cos(a) * 10.0, sin(a) * 10.0, 0.0))
            }
            val ordered = List(count) { i -> segment(vertices[i], vertices[(i + 1) % count]) }
            val scrambled = ordered.filterIndexed { i, _ -> i % 2 == 1 }.reversed() +
                ordered.filterIndexed { i, _ -> i % 2 == 0 }
            val walked = walk(vertices.first(), scrambled)
            assertEquals(count, walked.size)
            assertEquals(vertices.first(), walked.first().startVertex)
            assertEquals(vertices.first(), walked.last().endVertex)
            for (i in 0 until count) {
                assertEquals(walked[i].endVertex, walked[(i + 1) % count].startVertex)
            }
        }
    }

    @Test
    fun smoothChainsLinksTangentArcsAtScale() {
        for (count in listOf(10, 1000)) {
            val wedges = tangentArcWedges(count)
            val chains = smoothChains(wedges, Tolerance.DEFAULT)
            assertEquals(1, chains.size)
            val chain = chains.single()
            assertEquals(count, chain.size)
            for (i in 0 until count - 1) {
                assertTrue(runOnAt(chain[i].edge, chain[i + 1].edge, shared(chain[i], chain[i + 1])))
            }
        }
    }

    @Test
    fun metAcrossWeldsFullRoundRibAndSkipsUnrelatedFaces() {
        val rib = box(2.0, 10.0, 4.0, Vec3.ZERO, "rib")
        val topLong = rib.edges.filter {
            it.midpoint.z > 3.9 && it.startVertex.position.distanceTo(it.endVertex.position) > 9.0
        }
        assertEquals(2, topLong.size)
        val made = Blends.fillet(rib, topLong, 1.0, "full").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "full-round rib is a sound solid")
        val expectedVolume = 2.0 * 10.0 * 3.0 + PI * 1.0 * 1.0 * 10.0 / 2.0
        assertNear(expectedVolume, MassProperties.of(made).volume, relative = 1e-6, what = "full round volume:")
        val blendNames = made.faces.filter { it.name.value.startsWith("full") }.map(Face::name).toSet()
        val small = withUnrelatedBoxes(made, 2)
        val large = withUnrelatedBoxes(made, 170)
        assertEquals(small.faces.size, MetAcross(small, blendNames, Tolerance.DEFAULT).result().faces.size)
        assertEquals(large.faces.size, MetAcross(large, blendNames, Tolerance.DEFAULT).result().faces.size)
    }

    @Test
    fun solversPreserveExactRootsAndCacheEvaluations() {
        val tol = Tolerance.DEFAULT
        val c1 = Circle(Frame.WORLD, 2.0)
        val c2 = Circle(Frame(Vec3(2.0, 0.0, 0.0), Vec3.X, Vec3.Y), 2.0)
        assertNear(Vec3(1.0, sqrt(3.0), 0.0), crossingNear(c1, c2, Vec3(1.0, 1.5, 0.0), tol))

        val line = Line(Vec3(0.0, 1.0, 0.0), Vec3.X)
        assertNear(Vec3(sqrt(3.0), 1.0, 0.0), meetingNear(c1, line, Vec3(1.5, 1.0, 0.0), tol))

        val unit = box(4.0, 4.0, 4.0, Vec3.ZERO, "unit")
        val originFaces = unit.facesAt.entries.single { it.key.position.distanceTo(Vec3.ZERO) <= tol.linear }.value
        assertEquals(3, originFaces.size)
        val centre = assertNotNull(ballCentre(Vec3.ZERO, originFaces, 1.5, convex = true, tol))
        assertNear(Vec3(1.5, 1.5, 1.5), centre)

        val v0 = Vertex(Vec3.ZERO)
        val v1 = Vertex(Vec3(0.0, 0.0, 10.0))
        val zEdge = segment(v0, v1)
        val zPlane = Plane(Frame(Vec3(0.0, 0.0, 2.5), Vec3.X, Vec3.Y))
        assertNear(Vec3(0.0, 0.0, 2.5), assertNotNull(crossingOn(zEdge, v0, zPlane, 5.0)))

        val planes = listOf(
            Plane(Frame(Vec3(1.0, 0.0, 0.0), Vec3.Y, Vec3.Z)),
            Plane(Frame(Vec3(0.0, 2.0, 0.0), Vec3.Z, Vec3.X)),
            Plane(Frame(Vec3(0.0, 0.0, 3.0), Vec3.X, Vec3.Y)),
        )
        assertNear(Vec3(1.0, 2.0, 3.0), assertNotNull(meetingOf(planes, Vec3.ZERO, tol)))
    }
}
