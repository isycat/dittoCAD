package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.usesOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops

/**
 * This body with the spurs of its faces' outlines taken out: an edge a loop runs out along and straight back, with the
 * same face on both its sides, bounds nothing. Two fillets that met over a wall no thickness of which is left, as a
 * bore's and a plate's rim's where the bore's side reaches the plate's, leave one where they come off.
 Only the faces [before] did not hold can have one.
 */
internal fun Body.withoutSpurs(before: Body): Body {
    val cut = facesSince(before).mapNotNull { face ->
        val loops = face.loops.map { it.withoutSpurs() }
        if (loops == face.loops) null else face to listOf(face.withLoops(loops))
    }
    return withFaces(cut.toMap())
}

private fun Loop.withoutSpurs(): Loop {
    val kept = ArrayList<Coedge>()
    for (use in coedges) if (kept.lastOrNull() == use.reversed()) kept.removeLast() else kept += use
    // The loop closes on itself: a spur may be run out along at its end and back at its start.
    val round = (0..kept.size / 2).first { at -> at == kept.size / 2 || kept[at] != kept[kept.lastIndex - at].reversed() }
    val open = kept.subList(round, kept.size - round)
    return if (open.isEmpty() || open.size == coedges.size) this else Loop(open.toList())
}

/**
 * This body with each stretch one of its faces' outlines runs out along and straight back by another edge given to the
 * two faces across it: where those lie on one surface, the two edges are one curve from the vertex they share, the face
 * between them has nothing there, and the stretch parts only the two faces across. Two fillets that met in a mitre past
 * the corner of the faces they round, as a slot's two sides' along a ring's cone out past the slot's floor line, leave
 * one where they come off: the side's edge with the cone run on past the floor line, and back along the other side's.
 * The longer edge is cut where the shorter ends, and the shorter is the edge between the faces across.
 */
internal fun Body.withRetracedEdgesParted(tolerance: Tolerance): Body {
    val steps = generateSequence(retracedParted(faces, tolerance)) { retracedParted(it.faces, tolerance) }.toList()
    if (steps.isEmpty()) return this
    // The stretch parts two faces of one surface that the fillets alone kept apart: they are one face again.
    val pairs = steps.map { it.parted }
    val apart = { a: Face, b: Face -> pairs.any { (one, other) -> one in a.origins && other in b.origins } }
    val joined = Simplifier(tolerance, across = { a, b -> apart(a, b) || apart(b, a) }, bySurface = true).mergeFaces(steps.last().faces)
    return Body(joined, motion)
}

private class RetraceParted(val faces: List<Face>, val parted: Pair<FaceName, FaceName>)

/** A stretch [short] retraces of [long] in a loop of [face], from the vertex [at] they share. */
private class Retraced(val face: Face, val short: Coedge, val long: Coedge, val at: Vertex)

private fun retracedParted(faces: List<Face>, tolerance: Tolerance): RetraceParted? {
    val uses = usesOf(faces)
    val across = { face: Face, edge: Edge -> uses[edge].orEmpty().map { it.first }.singleOrNull { it !== face } }
    val found = faces.firstNotNullOfOrNull { face ->
        face.loops.firstNotNullOfOrNull { loop ->
            loop.coedges.indices.firstNotNullOfOrNull { at -> retracedAt(face, loop, at, across, tolerance) }
        }
    } ?: return null
    val (short, long) = found.short.edge to found.long.edge
    val end = if (short.startVertex === found.at) short.endVertex else short.startVertex
    val cut = long.parameterOf(end.position)
    val rest = if (long.startVertex === found.at) {
        Edge(long.curve, cut, long.end, end, long.endVertex)
    } else {
        Edge(long.curve, long.start, cut, long.startVertex, end)
    }
    val beside = checkNotNull(across(found.face, long))
    val other = checkNotNull(across(found.face, short))
    return RetraceParted(partedFaces(faces, found, rest, beside), beside.name to other.name)
}

private fun partedFaces(faces: List<Face>, found: Retraced, rest: Edge, beside: Face): List<Face> {
    val (short, long) = found.short.edge to found.long.edge
    return faces.map { face ->
        when {
            face === found.face -> face.withLoops(
                face.loops.map { loop ->
                    Loop(loop.coedges.filter { it.edge !== short }.map { use -> if (use.edge === long) Coedge(rest, use.forward) else use })
                },
            )
            face === beside -> face.withLoops(
                face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            val stretch = Coedge(short, (short.startVertex === found.at) == (use.startVertex === found.at))
                            when {
                                use.edge !== long -> listOf(use)
                                use.startVertex === found.at -> listOf(stretch, Coedge(rest, use.forward))
                                else -> listOf(Coedge(rest, use.forward), stretch)
                            }
                        },
                    )
                },
            )
            else -> face
        }
    }
}

private fun retracedAt(face: Face, loop: Loop, at: Int, across: (Face, Edge) -> Face?, tolerance: Tolerance): Retraced? {
    val (first, second) = loop.coedges[at] to loop.coedges[(at + 1) % loop.coedges.size]
    val apart = first.edge !== second.edge && first.endVertex === second.startVertex
    val joined = apart && !first.edge.isClosed && !second.edge.isClosed
    if (!joined || !onOneSurface(face, first, second, across) || !oneWayFrom(first, second, tolerance)) return null
    val within = { edge: Edge, t: Double -> t > minOf(edge.start, edge.end) && t < maxOf(edge.start, edge.end) }
    val reaches = { whole: Coedge, far: Vertex ->
        whole.edge.distanceTo(far.position) <= tolerance.linear && within(whole.edge, whole.edge.parameterOf(far.position))
    }
    return when {
        reaches(second, first.startVertex) -> Retraced(face, first, second, first.endVertex)
        reaches(first, second.endVertex) -> Retraced(face, second, first, first.endVertex)
        else -> null
    }
}

/** Whether the faces beside [face] across two of its edges are two faces on one surface. */
private fun onOneSurface(face: Face, first: Coedge, second: Coedge, across: (Face, Edge) -> Face?): Boolean {
    val (one, other) = across(face, first.edge) to across(face, second.edge)
    return one != null && other != null && one !== other && one.surface == other.surface
}

/** Whether [first] back from its end and [second] on from its start leave their shared vertex the same way. */
private fun oneWayFrom(first: Coedge, second: Coedge, tolerance: Tolerance): Boolean {
    val leaving = { use: Coedge, from: Boolean ->
        val along = use.edge.curve.derivative(if (from) use.startParameter else use.endParameter).normalized()
        along * (if (use.forward == from) 1.0 else -1.0)
    }
    val (back, out) = leaving(first, false) to leaving(second, true)
    return (back dot out) > 0.0 && (back cross out).length <= tolerance.angular
}
