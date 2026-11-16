package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over

/**
 * [body] without [strip], the faces either side of it gone on to meet in the edge it lay over, and each of its ends
 * closed by a flat face on the plane of the end's edge: a fillet taken off where the fillets it runs on into stay, each
 * ending flat where the sharp edge begins. A side whose face does not go on to meet the other, as a fillet's that a
 * second fillet took the rest of, stands as it is, and a flat face touching it along the rail goes on in its place. An
 * end on the plane of the face beside it is one face with that. Null where the sides do not meet near the strip, or
 * something else of the body stands where they would ([Sharpening]).
 */
internal class Capping(private val body: Body, private val strip: Strip, asked: Tolerance) {
    private val tolerance: Tolerance = asked.over(body)

    private val name: String = strip.face.name.value

    fun result(): Body? = Sharpening(body, strip, tolerance).found()?.let { met ->
        val (gapless, anew) = capped(met.near, met.far, met.ends, met.corners.map(::Vertex))
        // Each new edge is laid where its two faces meet, every face keeping its surface.
        val placed = Resurfacing(gapless, Unrounding(emptySet(), emptySet()), tolerance, anew = anew).result()
        Body(named(joined(placed.faces, met.ends)))
    }

    /**
     * The body with the strip gone and the faces that close the gap in its place, each new edge a straight stand-in
     * between its corners until it is laid where its two faces meet, and those edges.
     */
    private fun capped(near: StripSide, far: StripSide, ends: List<StripEnd>, corners: List<Vertex>): Pair<Body, Set<Edge>> {
        val (first, last) = ends
        val (atFirst, atLast) = corners
        val between = { from: Vertex, to: Vertex ->
            val way = to.position - from.position
            Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
        }
        val ridge = between(atLast, atFirst)
        val nearPath = listOf(Coedge(between(first.near, atFirst), true), Coedge(ridge, false), Coedge(between(atLast, last.near), true))
        val farPath = listOf(Coedge(between(last.far, atLast), true), Coedge(ridge, true), Coedge(between(atFirst, first.far), true))
        val paths = mapOf(near to nearPath, far to farPath)
        val closing = mapOf(
            first to listOf(farPath.last().reversed(), nearPath.first().reversed()),
            last to listOf(nearPath.last().reversed(), farPath.first().reversed()),
        )
        // A face that goes on, or gives way, takes the new edges in place of the one it had along the strip.
        val swapped = paths.filterKeys { !it.stands }.entries.associate { (side, path) -> side.rail.reversed() to path } +
            closing.filterKeys { it.lies }.entries.associate { (end, path) -> end.edge.reversed() to path }
        val sides = paths.filterKeys { it.stands }.entries.mapIndexed { index, (side, path) ->
            faced(side.surface as Plane, listOf(side.rail) + path, ridge.midpoint, "$name.side${index + 1}")
        }
        val caps = closing.filterKeys { !it.lies }.entries.map { (end, path) ->
            faced(end.on, listOf(end.edge) + path, path.first().endVertex.position, "$name.end${ends.indexOf(end) + 1}")
        }
        val kept = body.faces.filterNot { it === strip.face }.map { face ->
            if (face.loops.none { loop -> loop.coedges.any { it in swapped } }) {
                face
            } else {
                val loops = face.loops.map { loop -> Loop(loop.coedges.flatMap { swapped[it] ?: listOf(it) }) }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            }
        }
        return Body(kept + sides + caps) to (nearPath + farPath).mapTo(HashSet()) { it.edge }
    }

    /** The face on [surface] within [loop], which begins with an edge the strip had: it lies from that edge [toward] the strip's sharp edge. */
    private fun faced(surface: Plane, loop: List<Coedge>, toward: Vec3, named: String): Face {
        val use = loop.first()
        val middle = (use.edge.start + use.edge.end) / 2
        val along = use.edge.curve.derivative(middle) * if (use.forward) 1.0 else -1.0
        val out = along cross (toward - use.edge.curve.point(middle))
        return Face(surface, (surface.frame.z dot out) > 0.0, listOf(Loop(loop)), FaceName(named))
    }

    /** [faces] with the edges a face beside an end now has in one line made one edge ([Simplifier]); no two of the body's faces are. */
    private fun joined(faces: List<Face>, ends: List<StripEnd>): List<Face> =
        if (ends.any { it.lies }) Simplifier(tolerance, body.faces.mapTo(HashSet()) { it.name }).run(faces) else faces

    /** [faces], each that holds a face the body had under that face's name. */
    private fun named(faces: List<Face>): List<Face> {
        val known = body.faces.mapTo(HashSet()) { it.name }
        return faces.map { face ->
            val was = face.origins.firstOrNull { it in known }
            if (was == null || was == face.name) face else Face(face.surface, face.forward, face.loops, was, face.origins)
        }
    }
}
