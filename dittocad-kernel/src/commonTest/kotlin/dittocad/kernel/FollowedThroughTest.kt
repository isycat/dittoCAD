package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A face moved across a file's round, the round a B-spline: the curve where the face meets the round anew is followed
 * from the middle of the edge it stands for, not found by searching about the edge for every curve the two meet in. That
 * search was most of each trial move of a pull's range on the DC motor file's B-spline body, ten seconds a face.
 */
class FollowedThroughTest {
    /** A block 40 by 30 by 20 with one edge of its top rounded at [RADIUS], the round's surface a rational B-spline. */
    private fun block(): Body {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val top = box.faces.single { it.name == FaceName("block.top") }
        val rounded = Blends.fillet(box, listOf(top.edges.first()), RADIUS, "round").orThrow()
        return Body(rounded.faces.map { face -> if (face.surface is Cylinder) splined(face) else face })
    }

    /** [face], a quarter of a cylinder between two straight rails, on the same quarter written as a rational B-spline. */
    private fun splined(face: Face): Face {
        val cylinder = face.surface as Cylinder
        val axis = cylinder.frame.z
        val along = { p: Vec3 -> (p - cylinder.frame.origin) dot axis }
        val rails = face.edges.filter { it.curve is Line }
        val spokes = rails.map { rail -> rail.startVertex.position.let { it - cylinder.frame.origin - axis * along(it) } }
        val ends = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(along)
        val net = listOf(ends.min(), ends.max()).map { t ->
            val centre = cylinder.frame.origin + axis * t
            listOf(centre + spokes[0], centre + spokes[0] + spokes[1], centre + spokes[1])
        }
        val weights = List(2) { listOf(1.0, sqrt(0.5), 1.0) }
        val surface = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net, weights)
        val middle = face.edges.first().midpoint
        val outward = (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0
        return Face(surface, outward, face.loops, face.name)
    }

    @Test
    fun anEndOfTheRoundMovedInFollowsTheCurveItMeetsTheRoundIn() {
        val body = block()
        val round = body.faces.single { it.surface is BSplineSurface }
        val axis = round.edges.first { it.curve is Line }.let { (it.endVertex.position - it.startVertex.position).normalized() }
        val end = body.faces.first { face ->
            face.surface !is BSplineSurface &&
                abs(face.normalAt(face.edges.first().midpoint) dot axis) > 0.99
        }
        val section = 30.0 * 20.0 - RADIUS * RADIUS * (1.0 - PI / 4)
        val length = if (abs(axis.x) > 0.99) 40.0 else 30.0
        val volume = checkedProperties(body).volume
        assertNear(section * length, volume, 1e-6, "the block with its round")
        val before = TracingWork.cells
        val moved = Shells.moveFace(body, end.name, -MOVE).orThrow()
        assertTrue(TracingWork.cells - before <= CELLS, "${TracingWork.cells - before} cells looked at")
        assertNear(section * (length - MOVE), checkedProperties(moved).volume, 1e-6, "the block that much shorter:")
        assertEquals(body.faces.size, moved.faces.size, "the same faces")
    }

    /**
     * A pin whose round wall is written as two halves on one rational B-spline, as a file writes a hole: its top meets
     * the wall in one circle, two edges of it. Moved, the circle is followed once, from the first edge, and the second
     * takes it: on the DC motor file each of a round's two edges followed the same closed curve, 42 mm in some 100,000
     * steps, again.
     */
    @Test
    fun twoEdgesOnOneCurveFollowItOnce() {
        val circle = listOf(Vec2(-PIN, 0.0), Vec2(PIN, 0.0)).map { Segment.ArcTo(it, Vec2(0.0, 0.0), true) }
        val pin = Solids.extrude(Profile(ProfileLoop.Path(Vec2(PIN, 0.0), circle)), Frame.WORLD, PIN_HEIGHT, "pin").orThrow()
        val w = sqrt(0.5)
        val around =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val wall = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0),
            listOf(0.0, 0.0, PIN_HEIGHT, PIN_HEIGHT),
            around.map { (x, y) -> listOf(Vec3(x * PIN, y * PIN, 0.0), Vec3(x * PIN, y * PIN, PIN_HEIGHT)) },
            around.indices.map { if (it % 2 == 0) listOf(1.0, 1.0) else listOf(w, w) },
        )
        val body = splinedCircles(
            Body(
                pin.faces.map { face ->
                    if (face.surface !is Cylinder) return@map face
                    val middle = face.edges.first().midpoint
                    Face(wall, (wall.normal(wall.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
                },
            ),
        )
        val top = body.faces.single { it.surface !is BSplineSurface && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        assertEquals(2, top.edges.size, "the top meets the wall in two edges")
        val before = TracingWork.followed
        val moved = Shells.moveFace(body, top.name, -MOVE).orThrow()
        assertEquals(1L, TracingWork.followed - before, "the circle followed once")
        assertNear(PI * PIN * PIN * (PIN_HEIGHT - MOVE), checkedProperties(moved).volume, 1e-6, "the pin that much shorter:")
    }

    /**
     * A move dropped while the curve is followed stops there, within a step: the walk along it asks whether the move is
     * still wanted at every step, as the move itself asks only between its stages. A range dropped on the DC motor file
     * ran on for a minute and more in one trace.
     */
    @Test
    fun aMoveDroppedWhileItsCurveIsFollowedStopsThere() {
        val body = splinedCircles(block())
        val round = body.faces.single { it.surface is BSplineSurface }
        val axis = round.edges.first { it.curve is Line }.let { (it.endVertex.position - it.startVertex.position).normalized() }
        val end = body.faces.first { face ->
            face.surface !is BSplineSurface &&
                abs(face.normalAt(face.edges.first().midpoint) dot axis) > 0.99
        }
        // Moved once first: what the surface keeps of its first reading, as its bends, is read once and counted then.
        assertNotNull(Shells.moveFaceWhile(body, end.name, -MOVE) { true })
        var asks = 0
        assertNotNull(Shells.moveFaceWhile(body, end.name, -MOVE) { asks++ >= 0 })
        assertTrue(asks >= WALK_ASKS, "asked $asks times")
        var dropped = 0
        assertNull(Shells.moveFaceWhile(body, end.name, -MOVE) { dropped++ < asks / 2 })
        assertEquals(asks / 2 + 1, dropped, "asked no more once dropped")
    }

    /**
     * A block's side written as a flat B-spline, notched along its top edge by a leaning rod, its top raised by a little
     * and then by a little less, as a range's trial moves raise it: the notch and the side both stay, and meet where
     * they met, the notch's corners on the top sliding along that curve. The second move follows none of it again; it
     * follows only where the raised top meets the side. Each is the block made at that height.
     */
    @Test
    fun whereTwoFacesThatStayMeetIsFollowedOnceForEveryMove() {
        val block = { height: Double -> filed(Booleans.subtract(splineSided(box(BLOCK, BLOCK, height)), rod()).orThrow()) }
        val body = block(BLOCK)
        val counts = listOf(RAISE, RAISE * 0.8).map { by ->
            val before = TracingWork.followed
            val moved = Shells.moveFace(body, FaceName("box.top"), by).orThrow()
            assertNear(checkedProperties(block(BLOCK + by)).volume, checkedProperties(moved).volume, 1e-7, "raised $by:")
            TracingWork.followed - before
        }
        assertTrue(counts[0] > counts[1], "where the notch meets the side followed at the first move only: $counts")
    }

    /** [body] with its side facing +x written as a flat B-spline, a little larger than the side. */
    private fun splineSided(body: Body): Body {
        val corners = listOf(-1.0, BLOCK * 2)
        val wall =
            BSplineSurface(
                1,
                1,
                listOf(-1.0, -1.0, 2 * BLOCK, 2 * BLOCK),
                listOf(-1.0, -1.0, 2 * BLOCK, 2 * BLOCK),
                corners.map { y ->
                    corners.map { z -> Vec3(BLOCK, y, z) }
                },
            )
        return Body(
            body.faces.map { face ->
                val middle = face.edges.first().midpoint
                if (abs(face.normalAt(middle).x - 1.0) > 1e-9) return@map face
                Face(wall, (wall.normal(wall.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
            },
        )
    }

    /** [body] with circular edges on B-spline faces written as exact rational B-splines so moving follows the traced curve. */
    private fun splinedCircles(body: Body): Body {
        val written = body.edges.filter { edge ->
            edge.curve is Circle && body.facesOn(edge).any { it.surface is BSplineSurface }
        }.associateWith { edge ->
            val spline = edge.curve.asSpline(edge.start, edge.end, Tolerance.DEFAULT.linear)
            Edge(spline, spline.from, spline.to, edge.startVertex, edge.endVertex)
        }
        val relooped = { loop: Loop -> Loop(loop.coedges.map { Coedge(written[it.edge] ?: it.edge, it.forward) }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(relooped), it.name) })
    }

    /** [body] with each edge no line or conic written as a file writes one, a B-spline ending at its corners. */
    private fun filed(body: Body): Body {
        val written = body.edges.filter { it.curve !is Line && it.curve !is Circle && it.curve !is Ellipse }.associateWith { edge ->
            Edge(
                edge.curve.asSpline(edge.start, edge.end, Tolerance.DEFAULT.linear),
                edge.start,
                edge.end,
                edge.startVertex,
                edge.endVertex,
            )
        }
        assertTrue(written.isNotEmpty(), "the notch meets the side on a curve")
        val relooped = { loop: Loop -> Loop(loop.coedges.map { Coedge(written[it.edge] ?: it.edge, it.forward) }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(relooped), it.name) })
    }

    /** A rod leaning across the block's top edge on the B-spline side, notching it there. */
    private fun rod(): Body {
        val along = Vec3(-LEAN, 1.0, 1.0).normalized()
        val across = (along cross Vec3.X).normalized()
        val middle = Vec3(BLOCK, BLOCK / 2, BLOCK)
        return cylinder(ROD, BLOCK, Frame(middle - along * (BLOCK / 2), across, along cross across), "rod")
    }

    private companion object {
        const val RADIUS = 5.0
        const val PIN = 5.0
        const val PIN_HEIGHT = 10.0

        // Asked at every step of the walk along the curve, not only between the move's stages.
        const val WALK_ASKS = 20
        const val MOVE = 3.0
        const val BLOCK = 20.0
        const val ROD = 3.0
        const val LEAN = 0.3
        const val RAISE = 0.05

        // The search of the region about the edge looked at 392.
        const val CELLS = 100L
    }
}
