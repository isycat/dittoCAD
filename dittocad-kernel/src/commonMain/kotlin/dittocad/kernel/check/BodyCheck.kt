package dittocad.kernel.check

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesOutwardAt
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.parameterArea
import dittocad.numbers.Message

/** A defect the structural check found, with where it is. */
data class Finding(val said: Message, val at: Vec3? = null, val faces: List<FaceName> = emptyList()) {
    constructor(message: String, at: Vec3? = null, faces: List<FaceName> = emptyList()) : this(Message.of(message), at, faces)

    /** What is wrong, its sizes in millimetres. */
    val message: String get() = said.toString()
}

/** Structural and geometric checks every solid must pass. An empty list means the body is a valid closed solid. */
object BodyCheck {
    /** What is wrong with [body]. What is checked of each face alone is [tasks]' work: a face's check shares nothing with another's. */
    fun findings(body: Body, tolerance: Tolerance = Tolerance.DEFAULT, tasks: Tasks = Tasks.ONE_BY_ONE): List<Finding> =
        findings(body, tasks) { tolerance }

    /**
     * What is wrong with [body] at the resolution [worked] gives for it once each face's edges are gauged, as one that
     * takes the solid's own [Body.fit] for a file's accuracy: the faces are handed to [tasks] once for both.
     */
    fun findings(body: Body, tasks: Tasks, worked: (Body) -> Tolerance): List<Finding> {
        if (body.isEmpty) return emptyList()
        val alone = tasks.all(body.faces.map { face -> { face.alone } })
        val tolerance = worked(body)
        return closedLoops(body) +
            edgeUses(body, tolerance) +
            alone.flatMap { offEdges(it.face, it.strays, tolerance) } +
            alone.mapNotNull { it.crossing } +
            alone.mapNotNull { noArea(it.face, it.area, tolerance) } +
            euler(body) +
            orientation(body, tolerance)
    }

    /**
     * What one face's own check found: how far its edges stray from its surface, its boundary crossing itself, and the
     * [area] its boundary bounds, if that is asked of it.
     */
    internal class Alone(val face: Face, val strays: Map<Edge, Double>, val crossing: Finding?, val area: Double?)

    internal fun alone(face: Face): Alone = Alone(face, face.strays, simpleBoundary(face), boundedArea(face))

    private fun closedLoops(body: Body): List<Finding> = body.faces.flatMap { face ->
        face.loops.flatMap { loop ->
            loop.coedges.indices.mapNotNull { index ->
                val here = loop.coedges[index]
                val next = loop.coedges[(index + 1) % loop.coedges.size]
                if (here.endVertex === next.startVertex) {
                    null
                } else {
                    Finding("a loop of ${face.name} does not close", here.endVertex.position, listOf(face.name))
                }
            }
        }
    }

    /** Every edge is used exactly twice, once in each direction: the surface is closed and consistently oriented. */
    private fun edgeUses(body: Body, tolerance: Tolerance): List<Finding> {
        val uses = body.faces
            .flatMap { face -> face.loops.flatMap { loop -> loop.coedges.map { it.edge to (face.name to it.forward) } } }
            .groupBy({ it.first }, { it.second })
        return uses.mapNotNull { (edge, users) ->
            val directions = users.map { it.second }
            when {
                users.size != 2 -> Finding("an edge has ${users.size} uses", edge.midpoint, users.map { it.first })
                directions[0] == directions[1] -> Finding("an edge is used twice in one direction", edge.midpoint, users.map { it.first })
                edge.endGap > tolerance.linear -> {
                    val atStart = edge.startVertex.position.distanceTo(edge.curve.point(edge.start)) > tolerance.linear
                    Finding(
                        "an edge's ${if (atStart) "start" else "end"} vertex is off its curve",
                        (if (atStart) edge.startVertex else edge.endVertex).position,
                    )
                }

                else -> null
            }
        }
    }

    private fun offEdges(face: Face, strays: Map<Edge, Double>, tolerance: Tolerance): List<Finding> = strays.mapNotNull { (edge, gap) ->
        Finding(Message.say("an edge lies {} off ${face.name}", Message.Size.Length(gap)), edge.midpoint, listOf(face.name))
            .takeIf { gap > tolerance.linear }
    }

    /**
     * No two straight edges of a flat face cross: drawn in its plane, with exact orientation tests, none that are not
     * neighbours in one loop pass through each other. A face whose boundary does bounds no region, however well its
     * edges are used: a contact line run through a notch makes one. Curved edges are not tested here.
     */
    private fun simpleBoundary(face: Face): Finding? {
        val plane = face.surface as? Plane ?: return null
        val pieces = face.loops.flatMapIndexed { ring, loop ->
            loop.coedges.mapIndexedNotNull { index, use ->
                Piece(ring, index, loop.coedges.size, plane.parameters(use.startVertex.position), plane.parameters(use.endVertex.position))
                    .takeIf { use.edge.curve is Line }
            }
        }.sortedBy { minOf(it.from.x, it.to.x) }
        val crossing = pieces.indices.firstNotNullOfOrNull { i ->
            val first = pieces[i]
            val reach = maxOf(first.from.x, first.to.x)
            pieces.asSequence().drop(i + 1).takeWhile {
                minOf(it.from.x, it.to.x) <= reach
            }.firstOrNull { first.crosses(it) }?.let { first }
        }
        return crossing?.let {
            Finding("the boundary of ${face.name} crosses itself", plane.point((it.from + it.to) * HALF), listOf(face.name))
        }
    }

    /**
     * A face's loops bound an area on its surface. A boundary that runs the wrong way round its face, or the long
     * way round a surface that closes on itself, bounds what is left of the surface instead, and its area comes out
     * less than nothing: every edge of such a face can be used rightly and lie on it, and the solid's volume still be
     * wrong. Where the surface is a formula the area is integrated; where its points are found by a search, as a
     * B-spline's, the integral would cost more than all the rest of the check, and the area is read in the surface's
     * parameters from a few points of each edge. A searched surface that closes to a point is not asked.
     */
    private fun boundedArea(face: Face): Double? = when {
        !face.surface.isSearched -> face.boundedArea()
        face.surface.closings().isNotEmpty() -> null
        else -> outcomeOf { face.parameterArea() }.orNull()
    }

    /** A flat or rolled face's area may come out a little less than nothing where the face is a sliver; one read in parameters may not. */
    private fun noArea(face: Face, area: Double?, tolerance: Tolerance): Finding? = Finding(
        "the boundary of ${face.name} bounds no area: it runs the wrong way round the face, or the long way round its surface",
        face.bounds.center,
        listOf(face.name),
    ).takeIf { area != null && area < if (face.surface.isSearched) 0.0 else -tolerance.linear * face.bounds.size.length }

    private class Piece(val ring: Int, val index: Int, val size: Int, val from: Vec2, val to: Vec2) {
        private fun neighbours(other: Piece): Boolean =
            ring == other.ring && ((index + 1) % size == other.index || (other.index + 1) % size == index)

        fun crosses(other: Piece): Boolean = !neighbours(other) &&
            Predicates.orient2d(from, to, other.from) * Predicates.orient2d(from, to, other.to) < 0 &&
            Predicates.orient2d(other.from, other.to, from) * Predicates.orient2d(other.from, other.to, to) < 0
    }

    /** The Euler–Poincaré relation, `V - E + F - (L - F) = 2 (1 - G)`, gives a whole non-negative genus for every shell. */
    private fun euler(body: Body): List<Finding> = body.shells.mapNotNull { shell ->
        val edges = shell.flatMap { it.edges }.distinct()
        val vertices = edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        val loops = shell.sumOf { it.loops.size }
        val characteristic = vertices.size - edges.size + shell.size - (loops - shell.size)
        if (characteristic % 2 == 0 && characteristic <= 2) {
            null
        } else {
            Finding("a shell's Euler characteristic is $characteristic", shell.first().edges.first().midpoint)
        }
    }

    /**
     * Every shell faces outward. Each edge used once in each direction ties a face's orientation to its neighbours', so one
     * face decides its shell: a ray leaving it on its outward side crosses the boundary an even number of times. Where no
     * ray proves anything, the volume decides, integrated over every face.
     */
    private fun orientation(body: Body, tolerance: Tolerance): List<Finding> {
        val shells = body.shells.map { shell -> shell to outwardSample(body, shell, tolerance) }
        if (shells.any { it.second == null }) return volume(body)
        return shells.mapNotNull { (shell, sample) ->
            val (at, outward) = checkNotNull(sample)
            Finding("a shell is inside out", at, shell.map(Face::name)).takeIf { !outward }
        }
    }

    /**
     * A point of [shell] and whether the shell faces outward there, from the faces soonest sampled first: those with
     * the fewest edges a file fitted, each as long and of as many pieces as its file made it, then those with the
     * fewest edges. A ray that every surface it passes near meets by a formula is looked for first, among more faces:
     * one that passes near a pipe or a set-back corner is met with it by a search that costs thousands of times as much.
     */
    private fun outwardSample(body: Body, shell: List<Face>, tolerance: Tolerance): Pair<Vec3, Boolean>? {
        val soonestFirst = shell.sortedWith(compareBy({ face -> face.edges.count { it.curve is BSplineCurve } }, { it.edges.size }))
        return sampled(body, soonestFirst.filterNot { it.surface.isSearched }.take(FORMULA_FACES), tolerance, byFormula = true)
            ?: sampled(body, soonestFirst.take(SAMPLED_FACES), tolerance, byFormula = false)
    }

    private fun sampled(body: Body, faces: List<Face>, tolerance: Tolerance, byFormula: Boolean): Pair<Vec3, Boolean>? =
        faces.firstNotNullOfOrNull { face ->
            face.interiorPoints().take(SAMPLED_POINTS).firstNotNullOfOrNull { p ->
                body.facesOutwardAt(face, p, tolerance, byFormula)?.let { p to it }
            }
        }

    private fun volume(body: Body): List<Finding> {
        val volume = MassProperties.of(body).volume
        if (volume > 0.0) return emptyList()
        return listOf(Finding(Message.say("the body encloses a volume of {}", Message.Size.Volume(volume))))
    }

    private const val SAMPLED_FACES = 4
    private const val HALF = 0.5
    private const val FORMULA_FACES = 16
    private const val SAMPLED_POINTS = 4
}
