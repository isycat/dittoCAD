package dittocad.kernel

import dittocad.kernel.construct.HandedEdges
import dittocad.kernel.construct.HandedEdgesWork
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HandedEdgesWorkTest {
    private fun prism(sides: Int): Body {
        val r = 20.0
        val bottom = List(sides) { i ->
            val a = 2.0 * PI * i / sides
            Vertex(Vec3(r * cos(a), r * sin(a), 0.0))
        }
        val top = List(sides) { i ->
            val a = 2.0 * PI * i / sides
            Vertex(Vec3(r * cos(a), r * sin(a), 10.0))
        }
        fun edge(a: Vertex, b: Vertex): Edge {
            val d = b.position - a.position
            val len = d.length
            return Edge(Line(a.position, d / len), 0.0, len, a, b)
        }
        val botEdges = List(sides) { i -> edge(bottom[i], bottom[(i + 1) % sides]) }
        val topEdges = List(sides) { i -> edge(top[i], top[(i + 1) % sides]) }
        val upEdges = List(sides) { i -> edge(bottom[i], top[i]) }
        val botFace = Face(
            Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)),
            false,
            listOf(Loop(botEdges.reversed().map { Coedge(it, false) })),
            FaceName("bottom"),
        )
        val topFace = Face(
            Plane(Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)),
            true,
            listOf(Loop(topEdges.map { Coedge(it, true) })),
            FaceName("top"),
        )
        val wallFaces = List(sides) { i ->
            val next = (i + 1) % sides
            val origin = bottom[i].position
            val u = (bottom[next].position - origin).normalized()
            val v = Vec3.Z
            Face(
                Plane(Frame(origin, u, v)),
                false,
                listOf(
                    Loop(
                        listOf(
                            Coedge(botEdges[i], true),
                            Coedge(upEdges[next], true),
                            Coedge(topEdges[i], false),
                            Coedge(upEdges[i], false),
                        ),
                    ),
                ),
                FaceName("wall$i"),
            )
        }
        return Body(listOf(botFace, topFace) + wallFaces)
    }

    @Test
    fun finderCoedgeScansGrowLinearlyNotQuadraticallyWithRimEdges() {
        fun scansFor(sides: Int): Long {
            val body = prism(sides)
            val moving = body.faces.filter { it.name.value.startsWith("wall") && it.name.value.removePrefix("wall").toInt() % 2 == 1 }
            val movingSet = moving.toSet()
            val finder = HandedEdges.Finder(
                movedFaces = moving,
                facesOf = body.facesOf,
                facesAt = body.facesAt,
                stays = { it !in movingSet },
                gap = { _, _ -> 1.0 },
                tolerance = Tolerance.DEFAULT,
            )
            val scans0 = HandedEdgesWork.coedgeScans
            finder.runs()
            return HandedEdgesWork.coedgeScans - scans0
        }

        val small = scansFor(20)
        val large = scansFor(200)
        // Each edge on top/bottom triggers pastEdge, yet top/bottom coedges are indexed once (4 * sides, not O(sides^2)).
        assertEquals(80L, small, "20-side prism scans stay linear (4 * sides): $small")
        assertEquals(800L, large, "200-side prism scans stay linear (4 * sides), not O(sides^2): $large")
        assertEquals(small * 10L, large, "coedge scans scale strictly linearly from 20 to 200 sides ($small vs $large)")
    }

    @Test
    fun finderSkipsGapEvaluationWhenNoThirdKeptFaceMeetsEdgeEnds() {
        val body = prism(40)
        val top = body.faceCalled(FaceName("top"))!!
        val walls = body.faces.filter { it.name.value.startsWith("wall") }
        var gapCalls = 0L
        val finder = HandedEdges.Finder(
            movedFaces = walls,
            facesOf = body.facesOf,
            facesAt = body.facesAt,
            stays = { it === top || it.name == FaceName("bottom") },
            gap = { _, _ ->
                gapCalls++
                1.0
            },
            tolerance = Tolerance.DEFAULT,
        )
        assertEquals(emptyList(), finder.runs())
        assertEquals(0L, gapCalls, "edges with no third kept face at either end must skip gap()")
    }

    @Test
    fun handedEdgesResultPreservesRunFacesAcrossTenAndThousandUnrelatedSolids() {
        fun measure(unrelated: Int): Pair<Long, Boolean> {
            val primary = box(10.0, 10.0, 10.0)
            val template = box(4.0, 4.0, 4.0)
            val extras = (0 until unrelated).flatMap { i ->
                template.transformed(Transform.translation(Vec3(100.0 + 10.0 * i, 0.0, 0.0)))
                    .renamed { FaceName("extra$i.${it.value}") }
                    .faces
            }
            val body = carriedBody(Body(primary.faces + extras), emptyMap(), emptyList())
            val reads0 = FaceReads.faces
            val out = HandedEdges(body, emptyList()) { true }.result()
            val reads = FaceReads.faces - reads0
            assertTrue(out != null && out.faces is RunFaces, "HandedEdges.result preserves RunFaces")
            return reads to (out.faces.size == body.faces.size)
        }

        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.second && large.second)
        assertEquals(small.first, large.first, "HandedEdges.result reads identical faces for 10 vs 1,000 unrelated solids")
    }
}
