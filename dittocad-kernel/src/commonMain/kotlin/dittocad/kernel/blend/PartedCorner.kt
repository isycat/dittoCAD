package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * Two opposite blends at a corner of four faces that has come apart into two corners of three, joined by a short edge
 * [short] left sharp: blend [a] ends at one of its ends, blend [b] at the other, and the short edge lies between a face of
 * each. Ended each on its own corner, each would run on past the short edge's far end, so they meet each other over it
 * instead, as they do where the four faces meet at one point ([twoApart]): in one seam where their surfaces cross,
 * the short edge lying under them, gone. Their axes no longer meet, so the seam is no ellipse in one plane but the curve
 * their surfaces cross in. Each of the two edges left sharp, one at each corner, ends where the first of the two blends'
 * contacts on its faces reaches it, coming from its far end; from there the blend it reaches first runs on into the
 * other blend's face, which cuts it, until that face meets the other blend's contact: there the seam starts.
 */
internal class PartedCorner(private val corners: Corners, val short: Edge, val a: Sweep, val b: Sweep) {
    private val tolerance = corners.tolerance

    /** The faces the short edge lies between: [a]'s and [b]'s. */
    private val shortA: Face = if (a.forward.edges.contains(short)) a.forward else a.backward
    private val shortB: Face = if (b.forward.edges.contains(short)) b.forward else b.backward

    /** [a]'s end and [b]'s, the short edge's two ends. */
    val atA: Vertex = if (a.edge.startVertex === short.startVertex ||
        a.edge.endVertex === short.startVertex
    ) {
        short.startVertex
    } else {
        short.endVertex
    }
    val atB: Vertex = if (atA === short.startVertex) short.endVertex else short.startVertex

    /** One end of the seam: where the blends meet over [sharp], the edge left sharp at the corner [at], between [faceA] and [faceB]. */
    private inner class Meeting(val sharp: Edge, at: Vertex, faceA: Face, faceB: Face) {
        private val line = lineOf(sharp)
        private val far = if (sharp.startVertex === at) sharp.endVertex.position else sharp.startVertex.position
        private val reachA = meet(a.contact(faceA), line, tolerance)
        private val reachB = meet(b.contact(faceB), line, tolerance)
        private val aFirst = reachA.distanceTo(far) <= reachB.distanceTo(far)

        /** The blend whose contact reaches the sharp edge first from its far end, and its face there. */
        val near: Sweep = if (aFirst) a else b
        val nearFace: Face = if (aFirst) faceA else faceB

        /** The other blend's face, which cuts [near]. */
        val farFace: Face = if (aFirst) faceB else faceA
        val foot = Vertex(if (aFirst) reachA else reachB)
        val start = Vertex(crossingOn((if (aFirst) b else a).contact(farFace), near, foot.position))
        val cut: Edge = along(section(near.surface, planeOf(farFace), tolerance), foot, start, at.position)
    }

    /** Where [line], a contact line of one blend, crosses the other blend's surface [sweep], nearest [near]. */
    private fun crossingOn(line: Line, sweep: Sweep, near: Vec3): Vec3 {
        val at = line.parameter(near)
        val reach = sweep.setback * REACH
        return curveSurfaceContact(line, at - reach, at + reach, sweep.surface, tolerance).parameters.map(line::point)
            .minByOrNull { it.distanceTo(near) }
            ?: notBuilt("whose contact misses the other blend")
    }

    private fun notBuilt(what: String): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "two blends meeting over a short edge left sharp between their corners $what are not built yet",
        listOf(short.midpoint),
        listOf(a.forward, a.backward, b.forward, b.backward).map(Face::name),
    )

    /** The meeting at [a]'s corner, over the edge left sharp there, and at [b]'s. */
    private val ofA: Meeting
    private val ofB: Meeting
    private val seam: Edge

    init {
        val sharpAtA = corners.turnsAt(atA).flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
            .single { it !== a.edge && it !== short }
        val sharpAtB = corners.turnsAt(atB).flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
            .single { it !== b.edge && it !== short }
        ofA = Meeting(sharpAtA, atA, a.other(shortA), shortB)
        ofB = Meeting(sharpAtB, atB, shortA, b.other(shortB))
        val crossed = (intersect(a.surface, b.surface, tolerance) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        val curve = crossed.minByOrNull { curve ->
            listOf(ofA.start, ofB.start).maxOf { curve.point(curve.parameter(it.position)).distanceTo(it.position) }
        } ?: notBuilt("whose surfaces do not cross")
        if (listOf(ofA.start, ofB.start).any { curve.point(curve.parameter(it.position)).distanceTo(it.position) > tolerance.linear }) {
            notBuilt("whose seam misses where their contacts end")
        }
        seam = along(curve, ofA.start, ofB.start, short.midpoint)
    }

    /** What happens at [vertex], one of the short edge's ends. */
    fun joint(vertex: Vertex): Joint {
        val own = if (vertex === atA) ofA else ofB
        val mine = if (vertex === atA) a else b
        val contacts = listOf(ofA, ofB).flatMap { m ->
            val other = if (m.near === a) b else a
            listOf((m.near.edge to m.nearFace) to m.foot, (other.edge to m.farFace) to m.start)
        }.filter { (key, _) -> key.first === mine.edge }.toMap()
        val ends = listOf(ofA, ofB).filter { it.near === mine }.map { it.cut }
        return Joint(
            ends = mapOf(own.sharp to own.foot),
            contacts = contacts,
            links = mapOf(own.farFace to listOf(own.cut)),
            blendEnds = mapOf(mine.edge to listOf(seam) + ends),
            gone = setOf(short),
        )
    }

    companion object {
        /** How far, in set-backs, along a contact line its crossing with the other blend is looked for. */
        private const val REACH = 1000.0
    }
}
