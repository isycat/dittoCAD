package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A bar joined to a collar at its end, flush with it, the collar's radius a little under the bar's half diagonal, so the
 * bar's corners poke out of the collar's wall and its top, and end in nubs on the end face. A side moved in far enough
 * sinks both its corners into the collar along its whole height: each nub closes, the collar's wall pieces and top
 * pieces either side of each corner become one, and the corner edges begin on the collar's top. The body is the bar
 * built that much narrower and joined to the collar, face for face (cut bench motor "solid 10709.face8" moved in).
 */
class CollarCornerTest {
    @Test
    fun aFlatSideMovedInSinksItsCornersIntoTheCollar() = assertSinks { it }

    /** The same, the side written as a B-spline of one degree each way through its plane, as a file may write it. */
    @Test
    fun aSideWrittenAsASplineMovedInSinksItsCornersIntoTheCollar() = assertSinks { splined(it, side(it)) }

    /** The same, each edge up the collar's wall beside a corner written in two pieces, as a file may write it. */
    @Test
    fun aSideWhoseCollarEdgesAreWrittenInTwoPiecesSinksItsCornersIntoTheCollar() = assertSinks(FAR_PIECES, ::halved)

    /** [written] moved in, as the bar built narrower, with [kept] more corners and edges where the file wrote an edge in pieces the move leaves. */
    private fun assertSinks(kept: Int = 0, written: (Body) -> Body) {
        val body = written(bar())
        val moved = Shells.moveFace(body, side(bar()), -IN).orThrow()
        val expected = bar(narrower = IN)
        val (want, got) = checkedProperties(expected) to checkedProperties(moved)
        assertNear(want.volume, got.volume, what = "the bar narrower:")
        assertNear(want.area, got.area, what = "the bar narrower's area:")
        assertEquals(expected.faces.size, moved.faces.size, "faces: ${moved.faces.map { it.name }}")
        assertEquals(expected.edges.size + kept, moved.edges.size, "edges")
        assertEquals(expected.vertices.size + kept, moved.vertices.size, "corners")
        // The wall's three pieces round the moved side are one face, answering to each piece's name.
        val walls = body.faces.filter { it.name.value.startsWith("collar.side") }
        val merged = moved.faces.filter { face -> face.name.value.startsWith("collar.side") && face.origins.size > 2 }
        assertEquals(1, merged.size, "one wall merged")
        assertEquals(walls.size - 1, walls.count { it.name in merged.single().origins }, "the wall answers to the three pieces")
    }

    private fun bar(narrower: Double = 0.0): Body = Booleans.union(
        box(2 * HALF_X - narrower, 2 * HALF_Y, HEIGHT, Vec3(-HALF_X, -HALF_Y, 0.0), "bar"),
        cylinder(RADIUS, COLLAR, Frame.WORLD, "collar"),
    ).orThrow()

    /** The bar's side facing +x. */
    private fun side(body: Body): FaceName =
        body.faces.single { face -> face.name.value.startsWith("bar.side") && face.normalAt(face.edges.first().midpoint).x > ALONG }.name

    /** [body] with face [name] on a B-spline of one degree each way spanning its plane. */
    private fun splined(body: Body, name: FaceName): Body = Body(
        body.faces.map { face ->
            val plane = face.surface as? Plane
            if (plane == null || face.name != name) return@map face
            val (o, x, y) = Triple(plane.frame.origin, plane.frame.x * SPAN, plane.frame.y * SPAN)
            val flat = BSplineSurface(1, 1, KNOTS, KNOTS, listOf(listOf(o - x - y, o - x + y), listOf(o + x - y, o + x + y)))
            val middle = face.edges.first().midpoint
            Face(flat, (flat.normal(flat.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name, face.origins)
        },
    )

    /** [body] with each edge between a side of the bar and the collar's wall in two edges, split at its middle. */
    private fun halved(body: Body): Body {
        val users = body.faces.flatMap { face -> face.edges.map { it to face.name.value } }.groupBy({ it.first }, { it.second })
        val halves = body.edges.filter { edge ->
            users.getValue(edge).let { names ->
                names.any { it.startsWith("bar.side") } &&
                    names.any { it.startsWith("collar.side") }
            }
        }
            .associateWith { edge ->
                val t = (edge.start + edge.end) / 2
                val middle = Vertex(edge.curve.point(t))
                Edge(edge.curve, edge.start, t, edge.startVertex, middle) to Edge(edge.curve, t, edge.end, middle, edge.endVertex)
            }
        return Body(
            body.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                halves[use.edge]?.let { (first, second) ->
                                    if (use.forward) {
                                        listOf(
                                            Coedge(first, true),
                                            Coedge(second, true),
                                        )
                                    } else {
                                        listOf(Coedge(second, false), Coedge(first, false))
                                    }
                                } ?: listOf(use)
                            },
                        )
                    },
                )
            },
        )
    }

    private companion object {
        const val HALF_X = 3.0
        const val HALF_Y = 2.0
        const val HEIGHT = 10.0
        const val RADIUS = 3.5
        const val COLLAR = 2.0

        /** Far enough that the side's corners, at a radius of 3.44, lie inside the collar. */
        const val IN = 0.2
        const val ALONG = 0.99

        /** The edges up the wall at the bar's two far corners, which the move leaves in their two pieces. */
        const val FAR_PIECES = 4
        const val SPAN = 100.0
        val KNOTS = listOf(-1.0, -1.0, 1.0, 1.0)
    }
}
