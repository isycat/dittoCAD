package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A rim's fillet round an inside corner that a file wrote as B-splines in two pieces, one of them offset past the corner's axis. */
class GapRolledOverTest {
    /** A step whose inside corner is rounded, its top rim filleted. */
    private val whole: Body = run {
        val outline = listOf(Vec2(-WIDE, -WIDE), Vec2(WIDE, -WIDE), Vec2(WIDE, 0.0), Vec2(0.0, 0.0), Vec2(0.0, WIDE), Vec2(-WIDE, WIDE))
        val sharp = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "step").orThrow()
        val upright = sharp.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH / 2)) < NEAR }
        val round = Blends.fillet(sharp, listOf(upright), CORNER, "corner").orThrow()
        val rim = round.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).map { it.position }.all { abs(it.z - HIGH) < NEAR && it.x > -NEAR && it.y > -NEAR }
        }
        Blends.fillet(round, rim, RADIUS, "rim").orThrow()
    }

    /** The piece goes, and the ball of the other, rolled on, takes its place up to the straight fillet beyond. */
    @Test
    fun theFilletBesideAPieceOffsetPastItsAxisRollsOnOverIt() = listOf(0, 1).forEach { half ->
        val body = parted()
        val piece = FaceName("half$half")
        val made = FaceOffsets.offset(body, piece, FAR).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        assertEquals(body.faces.map { it.name } - piece, made.faces.map { it.name })
        assertTrue(made.edges.all { it in body.edges })
        assertEquals(volume(), made.properties.volume, NEAR)
    }

    /** By Pappus: what the rim's ball leaves off the corner of its section, along both straights and turned round the corner. */
    private fun volume(): Double {
        val step = 3 * WIDE * WIDE + CORNER * CORNER * (1 - PI / 4)
        val straight = 2 * (WIDE - CORNER) * RADIUS * RADIUS * (1 - PI / 4)
        val square = RADIUS * RADIUS * (CORNER + RADIUS / 2)
        val disc = RADIUS * RADIUS * PI / 4 * (CORNER + RADIUS) - RADIUS * RADIUS * RADIUS / 3
        return step * HIGH - straight - PI / 2 * (square - disc)
    }

    /** [whole] with the fillet round its corner cut in two halves across, each on a B-spline. */
    private fun parted(): Body {
        val bend = whole.faces.single { it.surface is Torus }
        val torus = bend.surface as Torus
        val coedges = bend.loops.single().coedges
        val first = coedges.indexOfFirst { abs((it.edge.curve as Circle).frame.z.z) > 1 - NEAR }
        val (rail, end, back, start) = coedges.drop(first) + coedges.take(first)
        val halves = listOf(rail, back).associate { it.edge to halved(it.edge) }
        val turned = { use: Coedge ->
            halves.getValue(use.edge).let { if (use.forward) it else it.reversed() }.map { Coedge(it, use.forward) }
        }
        val (from, to) = turned(rail).first().endVertex to turned(back).first().endVertex
        val out = Vec3(from.position.x - CORNER, from.position.y - CORNER, 0.0).normalized()
        val centre = Vec3(CORNER, CORNER, torus.frame.origin.z) + out * torus.major
        val (x, y) = (from.position - centre).normalized() to (to.position - centre).normalized()
        val across = Edge(Circle(Frame(centre, x, y), RADIUS), 0.0, PI / 2, from, to)
        val surface = torus.written(bend.edges.first().midpoint, bend.forward)
        val loops = listOf(
            listOf(turned(rail).first(), Coedge(across, true), turned(back).last(), start),
            listOf(turned(rail).last(), end, turned(back).first(), Coedge(across, false)),
        )
        val pieces = loops.mapIndexed { i, uses -> FaceName("half$i").let { Face(surface, true, listOf(Loop(uses)), it, setOf(it)) } }
        val beside = whole.faces.filter { it !== bend }.map { face ->
            face.withLoops(face.loops.map { loop -> Loop(loop.coedges.flatMap { if (it.edge in halves) turned(it) else listOf(it) }) })
        }
        return Body(beside + pieces)
    }

    private fun halved(edge: Edge): List<Edge> {
        val middle = (edge.start + edge.end) / 2
        val at = Vertex(edge.curve.point(middle))
        return listOf(Edge(edge.curve, edge.start, middle, edge.startVertex, at), Edge(edge.curve, middle, edge.end, at, edge.endVertex))
    }

    private companion object {
        const val WIDE = 5.0
        const val HIGH = 3.0
        const val CORNER = 0.5
        const val RADIUS = 0.3
        const val FAR = 0.6
        const val NEAR = 1e-9
    }
}
