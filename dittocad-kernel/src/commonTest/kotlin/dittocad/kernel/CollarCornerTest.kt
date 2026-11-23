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
    fun aFlatSideMovedInSinksItsCornersIntoTheCollar() = assertSinks(back = true) { it }

    /** The same, the side written as a B-spline of one degree each way through its plane, as a file may write it. */
    @Test
    fun aSideWrittenAsASplineMovedInSinksItsCornersIntoTheCollar() = assertSinks(back = true) { splined(it, side(it)) }

    /**
     * The bar built narrower, its corners inside the collar, and its side moved out: both corners come out of the collar,
     * parting its wall and its top. The body is the bar built that much wider and joined to the collar, face for face,
     * the collar's pieces named as the Boolean names them.
     */
    @Test
    fun aSideMovedOutTakesItsCornersOutThroughTheCollar() = assertComesOut(0.0)

    /** The same, the bar's other corners inside the collar too: the collar's wall and top go all the way round, and their loops become one. */
    @Test
    fun aSideMovedOutTakesItsCornersOutThroughAWholeCollar() = assertComesOut(IN)

    /** The bar built narrower, and [trimmed] narrower on its far side, its side moved out, as the bar built that much wider. */
    private fun assertComesOut(trimmed: Double) {
        val narrow = bar(narrower = IN, trimmed = trimmed)
        val moved = Shells.moveFace(narrow, side(narrow), IN).orThrow()
        val expected = bar(trimmed = trimmed)
        val (want, got) = checkedProperties(expected) to checkedProperties(moved)
        assertNear(want.volume, got.volume, what = "the bar wider:")
        assertNear(want.area, got.area, what = "the bar wider's area:")
        // The bar's end keeps its name: a Boolean names it after the pieces it merged it from, the nubs among them.
        val collar = { body: Body -> body.faces.map { it.name }.filter { it.value.startsWith("collar") }.toSet() }
        assertEquals(expected.faces.size, moved.faces.size, "faces: ${moved.faces.map { it.name }}")
        assertEquals(collar(expected), collar(moved), "the collar's pieces")
        assertEquals(expected.edges.size, moved.edges.size, "edges")
        assertEquals(expected.vertices.size, moved.vertices.size, "corners")
    }

    /** The same, each edge up the collar's wall beside a corner written in two pieces, as a file may write it. */
    @Test
    fun aSideWhoseCollarEdgesAreWrittenInTwoPiecesSinksItsCornersIntoTheCollar() = assertSinks(FAR_PIECES, written = ::halved)

    /**
     * [written] moved in, as the bar built narrower, with [kept] more corners and edges where the file wrote an edge in
     * pieces the move leaves; and moved out again, where [back], as it was: the corners come out of the collar and part it.
     */
    private fun assertSinks(kept: Int = 0, back: Boolean = false, written: (Body) -> Body) {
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
        if (back) assertMovesBack(body, side(body), -IN, moved)
    }

    /**
     * The collar standing [LOW] up the bar, away from its end: a side moved in sinks both its corners into the collar
     * between its bottom and its top. Each corner edge stops at the collar's bottom and begins again at its top, the
     * collar's wall, bottom and top pieces either side of each corner become one, and the side is parted in two, below
     * and above the collar: the bar built that much narrower, face for face.
     */
    @Test
    fun aFlatSideMovedInSinksItsCornersIntoACollarAwayFromTheBarsEnd() = assertSinksIntoBand { it }

    /** The same, the side written as a B-spline of one degree each way through its plane. */
    @Test
    fun aSideWrittenAsASplineMovedInSinksItsCornersIntoACollarAwayFromTheBarsEnd() = assertSinksIntoBand { splined(it, side(it)) }

    private fun assertSinksIntoBand(written: (Body) -> Body) {
        val body = written(bar(low = LOW))
        val moved = Shells.moveFace(body, side(body), -IN).orThrow()
        val expected = bar(narrower = IN, low = LOW)
        val (want, got) = checkedProperties(expected) to checkedProperties(moved)
        assertNear(want.volume, got.volume, what = "the bar narrower:")
        assertNear(want.area, got.area, what = "the bar narrower's area:")
        assertEquals(expected.faces.size, moved.faces.size, "faces: ${moved.faces.map { it.name }}")
        assertEquals(expected.edges.size, moved.edges.size, "edges")
        assertEquals(expected.vertices.size, moved.vertices.size, "corners")
        // The collar's wall, bottom and top pieces round the moved side are one face each, answering to the three pieces.
        listOf("collar.side", "collar.bottom", "collar.top").forEach { kind ->
            val pieces = body.faces.filter { it.name.value.startsWith(kind) }
            val merged = moved.faces.filter { face -> face.name.value.startsWith(kind) && face.origins.size > 2 }
            assertEquals(1, merged.size, "one $kind merged")
            assertEquals(pieces.size - 1, pieces.count { it.name in merged.single().origins }, "the $kind answers to the three pieces")
        }
        // The side is in two pieces, below and above the collar, each answering to the side's name.
        val sides = moved.faces.filter { side(body) in it.origins }
        assertEquals(2, sides.size, "the side parted in two: ${sides.map { it.name }}")
    }

    /** The bar, [narrower] on its side facing +x and [trimmed] on the side facing -x, joined to the collar standing [low] up it. */
    private fun bar(narrower: Double = 0.0, trimmed: Double = 0.0, low: Double = 0.0): Body = Booleans.union(
        box(2 * HALF_X - narrower - trimmed, 2 * HALF_Y, HEIGHT, Vec3(-HALF_X + trimmed, -HALF_Y, 0.0), "bar"),
        cylinder(RADIUS, COLLAR, Frame(Vec3(0.0, 0.0, low), Vec3.X, Vec3.Y), "collar"),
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

        /** How far up the bar the collar stands, when away from its end. */
        const val LOW = 1.0

        /** Far enough that the side's corners, at a radius of 3.44, lie inside the collar. */
        const val IN = 0.2
        const val ALONG = 0.99

        /** The edges up the wall at the bar's two far corners, which the move leaves in their two pieces. */
        const val FAR_PIECES = 4
        const val SPAN = 100.0
        val KNOTS = listOf(-1.0, -1.0, 1.0, 1.0)
    }
}
