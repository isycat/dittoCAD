package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ConeCorner
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val FLAT = 6.5
private const val HIGH = 6.5

/** How near, in millimetres, a corner where two surfaces touched is found again. */
private const val TOUCH = 1e-6
private const val CORNERS = 6

/** How much wider than the hexagon's corners the cone's foot is, that it cuts nothing there. */
private const val FOOT = 1.2

/**
 * A nut's top chamfered by a cone whose circle on the top touches each flat at its middle: there the cone lies in two
 * pieces either side, and the top, the flat and the cone's two pieces meet at one point. The top moved down meets each
 * flat along a short edge between two corners, one each side; moved up, its circle comes away from the flats, and the
 * two pieces of the cone part along a line of it. Each is the hexagonal prism of the new height, cut by the cone where
 * it stood, every face kept by name. Before, the top moved down found the one corner on one side alone and was a
 * sliver off, and moved up was refused.
 */
class ChamferedNutTest {
    /** The nut [high], its cone crossing the top [touch] out from the axis: at [FLAT], touching each flat. */
    private fun nut(high: Double, touch: Double = FLAT): Body {
        val corner = FLAT / cos(PI / CORNERS)
        val hexagon = (0 until CORNERS).map { Vec2(corner * cos(it * 2 * PI / CORNERS), corner * sin(it * 2 * PI / CORNERS)) }
        val prism = Solids.extrude(Profile.polygon(hexagon), Frame.WORLD, high, "p").orThrow()
        val wide = corner * FOOT
        val slope = tan(PI / CORNERS)
        val profile = Profile.polygon(
            listOf(
                Vec2(0.0, -1.0),
                Vec2(wide, -1.0),
                Vec2(wide, HIGH - (wide - touch) * slope),
                Vec2(
                    0.0,
                    HIGH + touch * slope,
                ),
            ),
        )
        val cone = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "k").orThrow()
        return Booleans.intersect(prism, cone).orThrow()
    }

    private fun halves(body: Body): List<Edge> {
        val flat = body.faces.first { it.normalAt(it.bounds.center).distanceTo(Vec3.Y) < TOUCH }
        return flat.edges.filter { edge -> body.facesOn(edge).any { it.surface is Cone } }
    }

    @Test
    fun separatelyFittedHalvesContinueAcrossTheTouchButNotOntoTheRim() {
        val body = nut(HIGH)
        val edge = halves(body).first()
        val turns = 2 * PI / (edge.end - edge.start)
        val bow = LOOSEST_FIT / 2
        val curve = hermiteThrough(
            { t -> edge.curve.point(t) + Vec3.Z * (bow * sin(turns * (t - edge.start))) },
            { t -> edge.curve.derivative(t) + Vec3.Z * (bow * turns * cos(turns * (t - edge.start))) },
            edge.start,
            edge.end,
            Tolerance.DEFAULT.linear,
        )
        val fitted = Edge(curve, edge.start, edge.end, edge.startVertex, edge.endVertex)
        val filed = body.refiled { listOf(if (it === edge) fitted else it) }
        val pieces = halves(filed)
        assertEquals(2, pieces.size)
        val split = listOf(edge.startVertex, edge.endVertex).single { filed.edgesEnding(it).size == 4 }
        assertTrue(pieces.all { it in filed.edgesEnding(split) })
        pieces.forEach { piece ->
            assertEquals(pieces.toSet(), Blends.tangentEdges(filed, listOf(piece)).toSet())
        }
    }

    @Test
    fun onlyTheSelectedHalvesAreBlendedAcrossTheTouch() {
        val body = nut(HIGH)
        val pieces = halves(body)
        fun checkBlend(blend: (List<Edge>) -> Body) {
            val half = blend(pieces.take(1))
            val whole = blend(pieces)
            assertTrue(checkedProperties(whole).volume < checkedProperties(half).volume)
            assertTrue(half.edges.any { it.distanceTo(pieces.last().midpoint) <= Tolerance.DEFAULT.linear })
            assertTrue(pieces.none { piece -> whole.edges.any { it.distanceTo(piece.midpoint) <= Tolerance.DEFAULT.linear } })
        }
        checkBlend { Blends.chamfer(body, it, 0.3, "chamfer").orThrow() }
        checkBlend { Blends.filletMade(body, it, 0.3, "fillet").orThrow() }
    }

    private fun assertTopMoved(by: Double) {
        val body = nut(HIGH)
        val top = body.faces.single { it.normalAt(it.bounds.center).distanceTo(Vec3.Z) < 1e-9 }
        val moved = Shells.moveFace(body, top.name, by).orThrow()
        assertNear(checkedProperties(nut(HIGH + by)).volume, checkedProperties(moved).volume, what = "the top moved $by")
        assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the top moved $by: its faces")
        assertEquals(body.vertices.size + CORNERS, moved.vertices.size, "the top moved $by: a corner more at each flat")
    }

    @Test
    fun theTopMovedDownMeetsEachFlatAlongAnEdge() {
        assertTopMoved(-0.005)
        assertTopMoved(-0.5)
    }

    @Test
    fun theTopMovedUpComesAwayFromTheFlats() {
        assertTopMoved(0.005)
        assertTopMoved(0.5)
    }

    /**
     * The top moved down and back up is the nut again: the corners its move down split, back where they were, are one
     * corner each, the short edge the split made between them closed to a point.
     */
    @Test
    fun theTopMovedDownAndBackIsTheNut() = listOf(0.005, 0.5).forEach { by ->
        val body = nut(HIGH)
        val top = body.faces.single { it.normalAt(it.bounds.center).distanceTo(Vec3.Z) < 1e-9 }
        val down = Shells.moveFace(body, top.name, -by).orThrow()
        // Where the circle touched the flat, the corner is found again only as near as the touch allows.
        assertMovesBack(body, top.name, -by, down, near = TOUCH)
    }

    /**
     * While the chamfer remains, the pieces of the cone move together: its pieces meet only at the points where its circle touches
     * the flats, and one moved alone could meet the next nowhere, the two lying parallel. Out, the circle crosses the
     * flats and the top meets each along a short edge; in, it comes away from them and the pieces join round the top.
     * Each is the nut with the cone that much further out or in: along the top, by the move over the sine of its slope.
     */
    @Test
    fun aPieceOfTheConeMovedIsTheWholeConeMoved() = listOf(0.05, -0.05, 0.3, -0.3).forEach { by ->
        val body = nut(HIGH)
        val piece = body.faces.first { it.surface is Cone }
        val moved = Shells.moveFace(body, piece.name, by).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "a piece of the cone moved $by: the check")
        val built = nut(HIGH, FLAT + by / sin(PI / CORNERS))
        assertNear(checkedProperties(built).volume, checkedProperties(moved).volume, what = "a piece of the cone moved $by")
    }

    @Test
    fun aCornerReachingTheFlatsLeavesTheOtherCornersCut() {
        val body = nut(HIGH)
        val piece = body.faces.first { it.surface is Cone && it.edges.size == 3 }
        val corner = FLAT / cos(PI / CORNERS)
        val prism = CORNERS * FLAT * corner * sin(PI / CORNERS) * HIGH
        val before = checkedProperties(body).volume
        val moved = Shells.moveFace(body, piece.name, corner - FLAT).orThrow()
        assertNear(before + (prism - before) / CORNERS, checkedProperties(moved).volume, what = "one restored corner")
        assertEquals(body.faces.size - 1, moved.faces.size)
    }

    @Test
    fun reachingTheCornerReadsOnlyItsThreeNeighbours() {
        val body = nut(HIGH)
        val piece = body.faces.first { it.surface is Cone && it.edges.size == 3 }
        val reach = FLAT / cos(PI / CORNERS) - FLAT
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val group = Body(body.faces + others)
            var seen = 0
            val change = ConeCorner(group, Tolerance.DEFAULT) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(change.moved(piece, reach))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(3, reads(10))
        assertEquals(3, reads(1000))
    }

    @Test
    fun connectedConePiecesReadOnlyTheirOwnCorners() {
        val stock = nut(HIGH)
        val piece = stock.faces.first { it.surface is Cone }
        val rings = stock.faces.filter { it.surface is Cone }.map { it.name }.toSet()
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(stock.faces + others)
            val index = model.facesAt
            val wide = model.faces.flatMap { wall ->
                wall.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it to wall }
            }.groupBy({ it.first }, { it.second })
            var read = 0
            val counted = object : Map<Vertex, List<Face>> by index {
                override fun get(key: Vertex) = index[key]?.also { read += it.size }
            }
            val picked = FaceMoves.piecesOf(model, piece, Tolerance.DEFAULT, counted)
            assertEquals(rings, picked)
            assertEquals(FaceMoves.piecesOf(model, piece, Tolerance.DEFAULT, wide).toList(), picked.toList())
            return read
        }
        val small = visits(10)
        assertTrue(small > 0)
        assertEquals(small, visits(1000))
    }
}
