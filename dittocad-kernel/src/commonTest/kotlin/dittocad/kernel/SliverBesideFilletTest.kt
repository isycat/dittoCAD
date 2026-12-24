package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LONG = 20.0
private const val DEEP = 10.0
private const val TALL = 10.0

/** The upright round at the block's corner, and the round along its top. */
private const val UPRIGHT = 3.0
private const val ROUND = 1.0

/** How far off square the block's end leans, so that a pull of its front slides the upright round along the end. */
private const val LEAN = PI / 18

/** How high the sliver at the top of the upright round is, and how far its radius is off the round's. */
private const val SLIVER = 0.007
private const val OFF = 2e-4

/** The radius the end bends with beside the sliver. */
private const val BEND = 50.0

/**
 * A file's fillet with a sliver cut from its end, a cylinder of nearly the fillet's radius between it and the corner's
 * patch, as some files leave at the foot of a flat. A face moved beside the fillet makes the sliver anew with it, as one round.
 */
class SliverBesideFilletTest {
    private val block: Body = run {
        val lean = Vec3(cos(LEAN), sin(LEAN), 0.0)
        val end = Solids.box(Vec3(4 * LONG, 4 * LONG, TALL + 2.0), "end", Frame(Vec3(0.0, -LONG, -1.0), lean, Vec3.Z cross lean)).orThrow()
        val block = Booleans.intersect(box(LONG + 10.0, DEEP, TALL, Vec3(-5.0, 0.0, 0.0)), end).orThrow()
        val corner = block.edges.filter { abs(it.midpoint.z - TALL / 2) < 1e-9 }.minBy { it.midpoint.x + it.midpoint.y }
        val upright = Blends.fillet(block, listOf(corner), UPRIGHT, "u").orThrow()
        val rounded = Blends.fillet(upright, upright.faces.single { it.name == FaceName("box.top") }.edges, ROUND, "r").orThrow()
        Body(
            rounded.faces.map { face ->
                val torus = face.surface as? Torus ?: return@map face
                Face(torus.written(face.edges.first().midpoint, face.forward), face.forward, face.loops, face.name)
            },
        )
    }

    private val upright: Face = block.faces.single { (it.surface as? Cylinder)?.radius == UPRIGHT }

    private val arc: Edge = upright.edges.filter { it.curve is Circle }.maxBy { it.midpoint.z }

    private val cut: Double = arc.midpoint.z - SLIVER

    /** The block's leaning end, which the upright round runs along. */
    private val end: Face = block.faces.filter {
        it.surface is Plane && it !== upright &&
            abs(it.normalAt(it.edges.first().midpoint).x) > 0.9
    }
        .single { face -> face.edges.any { it in upright.edges } }

    /**
     * [block] with the top [SLIVER] of its upright round a face of its own, and of its end beside it another, which
     * bends away from the end from there on as a file's fillet does: the sliver runs along that face and not the end.
     */
    private val filed: Body = run {
        val upEdges = (upright.edges + end.edges).distinct().filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        val parted = upEdges.associateWith { up ->
            val rising = (up.endVertex.position - up.startVertex.position).let { it / it.z }
            val t = up.curve.parameter(up.midpoint + rising * (cut - up.midpoint.z))
            val at = Vertex(up.curve.point(t))
            Edge(up.curve, up.start, t, up.startVertex, at) to Edge(up.curve, t, up.end, at, up.endVertex)
        }
        val at = { edge: Edge -> parted.getValue(edge).first.endVertex }
        val lowered = (arc.curve as Circle).let { Circle(it.frame.copy(origin = it.frame.origin - Vec3.Z * SLIVER), it.radius) }
        val under = { vertex: Vertex -> upEdges.filter { it in upright.edges }.map(at).minBy { it.position.distanceTo(vertex.position) } }
        val seam = Edge(lowered, arc.start, arc.end, under(arc.startVertex), under(arc.endVertex))
        val (from, to) = upEdges.filter { it in end.edges }.map(at)
        val along = (to.position - from.position).normalized()
        val across = Edge(Line(from.position, along), 0.0, from.position.distanceTo(to.position), from, to)
        val out = end.normalAt(end.edges.first().midpoint)
        val bent = Cylinder(Frame.fromZ(from.position - out * BEND, along), BEND)
        val cylinder = upright.surface as Cylinder
        Body(
            block.faces.flatMap { face ->
                val uses = face.loops.map { split(it, parted) }
                when (face) {
                    upright -> inTwo(uses.single(), seam).let { (low, high) ->
                        listOf(
                            Face(cylinder, face.forward, listOf(low), face.name),
                            Face(cylinder.copy(radius = UPRIGHT - OFF), face.forward, listOf(high), FaceName("sliver")),
                        )
                    }
                    end -> inTwo(uses.single(), across).let { (low, high) ->
                        listOf(Face(face.surface, face.forward, listOf(low), face.name), Face(bent, true, listOf(high), FaceName("bent")))
                    }
                    else -> listOf(Face(face.surface, face.forward, uses.map(::Loop), face.name))
                }
            },
        )
    }

    private fun split(loop: Loop, parted: Map<Edge, Pair<Edge, Edge>>): List<Coedge> = loop.coedges.flatMap { use ->
        val (first, second) = parted[use.edge] ?: return@flatMap listOf(use)
        if (use.forward) listOf(Coedge(first, true), Coedge(second, true)) else listOf(Coedge(second, false), Coedge(first, false))
    }

    /** The loop of [uses] parted along [seam]: what lies under it, and what lies over it. */
    private fun inTwo(uses: List<Coedge>, seam: Edge): Pair<Loop, Loop> {
        val over = { use: Coedge -> use.edge.midpoint.z > cut }
        val first = uses.indices.single { over(uses[it]) && !over(uses[(it + uses.size - 1) % uses.size]) }
        val (high, low) = (uses.drop(first) + uses.take(first)).partition(over)
        val closing = { part: List<Coedge> -> Loop(part + Coedge(seam, seam.startVertex === part.last().endVertex)) }
        return closing(low) to closing(high)
    }

    @Test
    fun aSliverOfAFilletGoesWithTheFilletItWasCutFrom() {
        assertEquals(block.faces.size + 2, filed.faces.size, "the sliver and the face beside it are faces of their own")
        listOf(0.5, -0.5).forEach { distance ->
            val whole = checkedProperties(Shells.moveFace(block, FaceName("box.side0"), distance).orThrow()).volume
            val moved = Shells.moveFace(filed, FaceName("box.side0"), distance).orThrow().properties.volume
            assertNear(whole - block.properties.volume, moved - filed.properties.volume, 1e-5, "the front pulled $distance")
        }
    }
}
