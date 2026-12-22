package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.OutlinePinches
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweptVolumes
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A flat face moved by the volume it sweeps past where its outline changes on the way: corner rounds of drafted walls
 * closing to their tips, a slot between leaning flanks closing along a line, and an edge the file holds as a hair.
 */
class SweptOutlineChangesTest {
    private fun moved(body: Body, face: String, distance: Double) = SweptVolumes.moved(body, FaceName(face), distance, Tolerance.DEFAULT)

    private fun volume(body: Body) = checkedProperties(body).volume

    /** A block [LONG] by [WIDE] and 10 mm high, its corners rounded 1 mm, its walls drafted in 1 in 20: the rounds close 20 mm up. */
    private fun tapered(): Body {
        val (right, back) = LONG - ROUND to WIDE - ROUND
        val outline = ProfileLoop.Path(
            Vec2(ROUND, 0.0),
            listOf(
                Segment.LineTo(Vec2(right, 0.0)),
                Segment.ArcTo(Vec2(LONG, ROUND), Vec2(right, ROUND), true),
                Segment.LineTo(Vec2(LONG, back)),
                Segment.ArcTo(Vec2(right, WIDE), Vec2(right, back), true),
                Segment.LineTo(Vec2(ROUND, WIDE)),
                Segment.ArcTo(Vec2(0.0, back), Vec2(ROUND, back), true),
                Segment.LineTo(Vec2(0.0, ROUND)),
                Segment.ArcTo(Vec2(ROUND, 0.0), Vec2(ROUND, ROUND), true),
            ),
        )
        val block = Solids.extrude(Profile(outline), Frame.WORLD, HIGH, "block").orThrow()
        val walls = block.faces.map { it.name }.filterTo(LinkedHashSet()) { ".side" in it.value }
        return Shells.draft(block, walls, atan(TAPER), Frame.WORLD).orThrow()
    }

    /** The volume of [tapered] made [high]: sharp cornered all the way, less what its rounds leave off as far as they go. */
    private fun taperedVolume(high: Double): Double {
        val sharp = LONG * WIDE * high - TAPER * (LONG + WIDE) * high * high + 4 * TAPER * TAPER * high * high * high / 3
        val left = (ROUND - TAPER * high).coerceAtLeast(0.0)
        return sharp - (4 - PI) * (ROUND * ROUND * ROUND - left * left * left) / (3 * TAPER)
    }

    @Test
    fun aTopPulledPastWhereItsCornerRoundsCloseGoesOnBetweenSharpCorners() {
        val body = tapered()
        for (distance in listOf(9.0, 10.0 - 1e-6, 10.0, 10.0 + 1e-3, 20.0)) {
            val pulled = moved(body, "block.top", distance)
            assertNear(taperedVolume(HIGH + distance), volume(pulled), 1e-7, "pulled out $distance:")
        }
        assertEquals(4, moved(body, "block.top", 20.0).faceCalled(FaceName("block.top"))?.edges?.size, "the top is sharp cornered")
    }

    /**
     * A block with a slot in its top from one end, round at the other, between flanks that lean in 1 in 10 as they rise,
     * 2 mm from its middle at the top: they meet 20 mm above it.
     */
    private fun slotted(): Body {
        val half = NARROW + LEAN * DEEP
        val slot = ProfileLoop.Path(
            Vec2(-HIGH, WIDE / 2 - half),
            listOf(
                Segment.LineTo(Vec2(RUN, WIDE / 2 - half)),
                Segment.ArcTo(Vec2(RUN, WIDE / 2 + half), Vec2(RUN, WIDE / 2), true),
                Segment.LineTo(Vec2(-HIGH, WIDE / 2 + half)),
                Segment.LineTo(Vec2(-HIGH, WIDE / 2 - half)),
            ),
        )
        val floor = Frame(Vec3(0.0, 0.0, HIGH - DEEP), Vec3.X, Vec3.Y)
        val upright = Solids.extrude(Profile(slot), floor, 2 * DEEP, "slot").orThrow()
        val flanks = upright.faces.filter { ".side" in it.name.value && it.bounds.max.x > 0.0 }.mapTo(LinkedHashSet()) { it.name }
        val cutter = Shells.draft(upright, flanks, atan(LEAN), floor).orThrow()
        return Booleans.subtract(box(LONG, WIDE, HIGH, name = "block"), cutter).orThrow()
    }

    /** What the slot takes from the block [high]: its straight run and half a cone, as far as its flanks go before they meet. */
    private fun slotVolume(high: Double): Double {
        val (foot, top) = NARROW + LEAN * DEEP to (NARROW - LEAN * (high - HIGH)).coerceAtLeast(0.0)
        return RUN * (foot * foot - top * top) / LEAN + PI * (foot * foot * foot - top * top * top) / (6 * LEAN)
    }

    @Test
    fun aTopPulledPastWhereASlotInItClosesGoesOnWhole() {
        val body = slotted()
        assertNear(LONG * WIDE * HIGH - slotVolume(HIGH), volume(body), 1e-9, "the block slotted:")
        for (distance in listOf(5.0, 20.0, 20.0 + 1e-3, 30.0)) {
            val pulled = moved(body, "block.top", distance)
            assertNear(LONG * WIDE * (HIGH + distance) - slotVolume(HIGH + distance), volume(pulled), 1e-7, "pulled out $distance:")
        }
        val closed = moved(body, "block.top", 30.0)
        assertEquals(1, closed.facesCalled(FaceName("block.top")).size, "the top is one face")
        assertEquals(1, closed.faceCalled(FaceName("block.top"))?.loops?.size, "nothing of the slot is left in the top")
    }

    /** A box with one of its upright edges a face [HAIR] wide, as another program's rounding leaves between two walls. */
    private fun hairy(): Body {
        val plain = box(LONG, WIDE, HIGH, name = "block")
        val upright = plain.facesOf.keys.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == LONG && it.position.y == WIDE }
        }
        val (one, other) = plain.facesOn(upright)
        val shifted = listOf(upright.startVertex, upright.endVertex).associateWith { Vertex(it.position - Vec3.X * HAIR) }
        val moved = LinkedHashMap<Edge, Edge>()
        val along = other.edges.filter { it !== upright }
        val twin = { edge: Edge ->
            moved.getOrPut(edge) {
                Edge(
                    edge.curve,
                    edge.start,
                    edge.end,
                    shifted[edge.startVertex] ?: edge.startVertex,
                    shifted[edge.endVertex] ?: edge.endVertex,
                )
            }
        }
        val beside = Edge(
            Line(upright.curve.point(0.0) - Vec3.X * HAIR, upright.curve.derivative(0.0)),
            upright.start,
            upright.end,
            shifted.getValue(upright.startVertex),
            shifted.getValue(upright.endVertex),
        )
        val short = shifted.map { (from, to) ->
            from to Edge(Line(from.position, -Vec3.X), 0.0, HAIR, from, to)
        }.toMap()
        val remade = plain.faces.map { face ->
            face.withLoops(
                face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            val bent = when {
                                face === other && use.edge === upright -> Coedge(beside, use.forward)
                                use.edge in along -> Coedge(twin(use.edge), use.forward)
                                else -> use
                            }
                            val corner = use.endVertex.takeIf { face !== one && face !== other }?.let { short[it] }
                            listOfNotNull(bent, corner?.let { Coedge(it, bent.endVertex === it.startVertex) })
                        },
                    )
                },
            )
        }
        val wall = checkNotNull(plain.faceCalled(other.name))
        val into = wall.loops.single().coedges.single { it.edge === upright }
        val strip = listOf(
            Coedge(upright, into.forward),
            Coedge(short.getValue(into.endVertex), true),
            Coedge(beside, !into.forward),
            Coedge(short.getValue(into.startVertex), false),
        )
        return Body(remade + Face(Plane((wall.surface as Plane).frame), wall.forward, listOf(Loop(strip)), FaceName("block.hair")))
    }

    @Test
    fun aTopWithAHairOfAnEdgeMovesAsIfItHadNone() {
        val body = hairy()
        assertEquals(7, body.faces.size, "the hair is a face")
        for (distance in listOf(-4.0, 6.0)) {
            assertNear(LONG * WIDE * (HIGH + distance), volume(moved(body, "block.top", distance)), 1e-8, "moved $distance:")
        }
    }

    /** An edge closed to nothing at a corner of the end's outline faces none of the others. */
    @Test
    fun anEdgeOfNoLengthClosesNoGap() {
        val block = box(10.0, 10.0, 10.0)
        val top = block.faces.first()
        val uses = top.loops.single().coedges
        val corner = uses.first().startVertex
        val none = Coedge(Edge(Line(corner.position, Vec3.X), 0.0, 0.0, corner, corner), true)
        val body = Body(block.faces.map { if (it === top) it.withLoops(listOf(Loop(listOf(none) + uses))) else it }, block.motion)
        assertNull(OutlinePinches(body, top.name, Tolerance.DEFAULT.linear).result())
    }

    private companion object {
        const val LONG = 50.0
        const val WIDE = 40.0
        const val HIGH = 10.0
        const val ROUND = 1.0
        const val TAPER = 0.05
        const val NARROW = 2.0
        const val LEAN = 0.1
        const val DEEP = 6.0
        const val RUN = 35.0
        const val HAIR = 5e-8
    }
}
