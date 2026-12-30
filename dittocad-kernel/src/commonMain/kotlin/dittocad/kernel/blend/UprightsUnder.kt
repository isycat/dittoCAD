package dittocad.kernel.blend

import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.construct.pairs
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesAround
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces

/**
 * Fillets or even chamfers of [picked] by [size], running round uprights rounded by less than that: no ball of the
 * blend's size rolls round such an upright's arc. The uprights' rounds come off with the chains they run on into, the
 * blend is made up to the sharp corner at its full size, and each round goes back after it, its ball rolling on from the
 * upright along the line where the blend's two sides meet. The corner is then one face smooth to both sides: between
 * fillets it is as wide as the round at its foot, smooth to it too, and narrows to a point; between chamfers it runs on
 * as a round of the same radius up to the face they end on. Where a blend may end on the arc ([endsOnArc]), picked with the
 * edge at one end of it alone, it runs out to the wall beyond, the round rolling on between it and that wall.
 */
internal class UprightsUnder(
    private val body: Body,
    private val picked: List<Edge>,
    private val size: Double,
    private val name: String,
    private val tolerance: Tolerance,
    private val endsOnArc: Boolean = false,
) {
    private val pickedAt by lazy {
        picked.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
    }
    private val rounds: List<Round> by lazy { picked.mapNotNull(::swallowed).distinctBy(Round::face) }

    /** The round smaller than the blend whose arc [edge] is, the blends either side of it picked with it; null elsewhere. */
    private fun swallowed(edge: Edge): Round? {
        if (edge.isClosed || edge.curve is Line) return null
        val (flat, others) = body.facesOn(edge).partition { it.surface is Plane }
        val onPlane = flat.singleOrNull()?.takeIf { insideArc(it, edge) } ?: return null
        val on = listOf(edge.startVertex, edge.endVertex).count { end ->
            pickedAt.getValue(end).any { it !== edge && onPlane in body.facesOn(it) }
        }
        val goesOn = on == 2 || (on == 1 && endsOnArc)
        return others.singleOrNull()?.takeIf { goesOn }?.let { Rounds.roundOf(body, it.name, tolerance) }
            ?.takeIf { endsOnArc || it.radius < size - tolerance.linear }
    }

    /** Whether [face] lies on the hollow side of its [edge], an arc of a circle or, on a leaning upright, of an ellipse. */
    private fun insideArc(face: Face, edge: Edge): Boolean {
        val use = body.usesOf.getValue(edge).first { it.first === face }.second
        val at = edge.midpoint
        val along = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross along) dot ((edge.startVertex.position + edge.endVertex.position) / 2.0 - at)) > 0.0
    }

    /** The rounds with every round of the chains they run on into, which come off and go back with them. */
    private val taken: List<Round> by lazy {
        val known = rounds.associateBy(Round::face)
        val members = LinkedHashSet<FaceName>()
        rounds.forEach { round ->
            members += round.chain
            members += round.face
        }
        members.mapNotNull { known[it] ?: Rounds.roundOf(body, it, tolerance) }
    }

    fun chamfer(section: Section.Flat, larger: (Body, List<Edge>) -> Outcome<Body>): Body? {
        val tilted = picked.any { it.curve is Ellipse }
        if (tilted) {
            val cut = if (section.even) section else section.alongPlane(body, picked).copy(corner = section.corner)
            return outcomeOf { LeanChamfer(body, picked, cut, name, tolerance).made() }.orNull() ?: made(section.corner, larger)
        }
        if (section.corner == BlendCorner.EVEN) return made(section.corner, larger)
        val arcs = picked.filterNot(Edge::isClosed).mapNotNull { it.curve as? Circle }
        return if (arcs.isEmpty() || (section.even && arcs.none { it.radius <= size + tolerance.linear })) {
            null
        } else {
            val cut = if (section.even) section else section.alongPlane(body, picked)
            outcomeOf { sweptChamfer(body, picked, cut, name, tolerance) }.orNull()
        }
    }

    /** The body blended so, [larger] making the blend of [size]; null where they run round no smaller round, or it is not made so. */
    fun made(larger: (Body, List<Edge>) -> Outcome<Body>): Body? = made(null, larger)

    private fun made(corner: BlendCorner?, larger: (Body, List<Edge>) -> Outcome<Body>): Body? = withRoundTries {
        if (rounds.isEmpty()) return@withRoundTries null
        val under = rounds.mapTo(LinkedHashSet(), Round::face)
        val off = taken.mapTo(LinkedHashSet(), Round::face)
        val sides = picked.map { edge -> body.facesOn(edge).map(Face::name) to edge }.filter { (faces, _) -> faces.none { it in under } }
        if (sides.any { (faces, _) -> faces.any { it in off } }) return@withRoundTries null
        Rounds.around(body, off, tolerance, Rounds.sharpAround(body, off, tolerance, Rounds.Taken.THESE)) { left ->
            outcomeOf {
                val bare = pointed(left)
                val between = LinkedHashMap<Pair<FaceName, FaceName>, List<Edge>>()
                val own = sides.flatMap { (faces, edge) ->
                    val pair = faces.first() to faces.last()
                    val shared = between.getOrPut(pair) { Blends.edgesBetween(bare, pair.first, pair.second) }
                    shared.filter { it.distanceTo(edge.midpoint) <= tolerance.linear }
                }.distinct()
                val within = tolerance.over(body).linear
                val sizes = taken.sortedByDescending(Round::radius).fold(emptyList<Pair<Double, List<Round>>>()) { groups, round ->
                    val last = groups.lastOrNull()
                    if (last != null && last.first - round.radius <= within) {
                        groups.dropLast(1) + (last.first to (last.second + round))
                    } else {
                        groups + (round.radius to listOf(round))
                    }
                }
                sizes.fold(larger(bare, own).orFail()) { made, (radius, back) -> back(bare, made, radius, back, corner) }
            }
        }.orNull()
    }

    /** [off] with the flat a round of a corner sharper than its walls lie apart leaves taken off too, so the walls meet in an edge. */
    private fun pointed(off: Body): Body {
        val flats = taken.map { Wedges.endNameOf(it.face) }.filterTo(LinkedHashSet()) { off.faceCalled(it) != null }
        return if (flats.isEmpty()) off else Heals.deleteFaces(off, flats, tolerance).orFail()
    }

    /** [made] with [rounds] of one [radius] put back along their edges and on over the fillets, under their own names. */
    private fun back(bare: Body, made: Body, radius: Double, rounds: List<Round>, corner: BlendCorner?): Body {
        val pairs = rounds.flatMapTo(LinkedHashSet()) { it.pairs() }
        val edges = pairs.flatMap { (one, other) -> Blends.edgesBetween(made, one, other) }.distinct()
        val run = tangentChains(made, edges + ridges(made, edges)) { edge -> made.facesOn(edge).any { bare.faceCalled(it.name) == null } }
        val names = rounds.flatMap { round ->
            round.pairs().map { (one, other) -> listOf(one.value, other.value).sorted().joinToString("|", "$name[", "]") to round.face }
        }.toMap()
        val balls = body.facesCalledAny(rounds.flatMapTo(LinkedHashSet()) { it.chain }).filter { it.surface is Sphere }
        val rolled = Blends.fillet(made, run, radius, name, tolerance).orFail()
        val called = rolled.facesSince(made).mapNotNull { face ->
            val was = names[face.name.value.substringBefore('#')] ?: balls.firstOrNull { sameBall(it, face) }?.name
            was?.let { face to listOf(Face(face.surface, face.forward, face.loops, it, face.origins)) }
        }
        val back = rolled.withFaces(called.toMap())
        return if (corner != null) swept(back, made, rounds.mapTo(LinkedHashSet(), Round::face), corner) else back
    }

    /**
     * [back] with each face that runs on from a round of [uprights] between the sides of a chamfer become the upright's
     * own arc carried on ([SweptUpright]), where it can be: a face of the upright's fillet, named as that names one.
     */
    private fun swept(back: Body, made: Body, uprights: Set<FaceName>, mode: BlendCorner): Body {
        val beside = back.facesCalledAny(uprights).flatMap { it.edges }.flatMap(back::facesOn).distinct()
        val corners = beside.filter {
            it.surface is Cylinder && it.name !in uprights && it.name.value.startsWith("$name[") && made.faceCalled(it.name) == null
        }
        return corners.map(Face::name).fold(back) { body, corner ->
            val rolled = checkNotNull(body.faceCalled(corner))
            val upright = rolled.edges.flatMap(body::facesOn).firstOrNull { it.name in uprights } ?: return@fold body
            val called = if (mode == BlendCorner.EVEN) {
                FaceName(upright.name.value.substringBefore('[') + corner.value.removePrefix(name))
            } else {
                corner
            }
            SweptUpright(body, rolled, upright, tolerance).laid(called, mode) ?: body.named(rolled, called)
        }
    }

    /**
     * The edges that run on over a chamfer from the ends of [uprights], where it meets the chamfer or the wall beside it:
     * such an edge turns off its upright, where the line two fillets meet in runs on from it. Of the edges there it lies
     * nearest straight on; a chamfer's foot, square to the upright or leaning with it, does not.
     */
    private fun ridges(made: Body, uprights: List<Edge>): List<Edge> {
        val away = { edge: Edge, from: Vertex ->
            if (edge.startVertex === from) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()
        }
        return uprights.filter { it.curve is Line }.flatMap { upright ->
            listOf(upright.startVertex, upright.endVertex).mapNotNull { end ->
                val opposed = made.edgesAround(end).filter { it !== upright }.associateWith { away(it, end) dot away(upright, end) }
                opposed.minByOrNull { it.value }?.takeIf { it.value < -tolerance.angular }?.key
            }
        }
    }

    private fun sameBall(one: Face, other: Face): Boolean {
        val (ball, there) = (one.surface as? Sphere) to (other.surface as? Sphere)
        return ball != null && there != null && ball.frame.origin.distanceTo(there.frame.origin) <= tolerance.linear
    }
}

private fun Body.named(face: Face, name: FaceName): Body {
    if (face.name == name) return this
    val renamed = Face(face.surface, face.forward, face.loops, name, face.origins)
    return carriedBody(this, mapOf(face to listOf(renamed)), emptyList())
}

/** A tangent chain takes one distance on its common flat, including where a round's own name sorts differently. */
private fun Section.Flat.alongPlane(body: Body, picked: List<Edge>): Section.Flat {
    val flat = picked.map { body.facesOn(it).filter { face -> face.surface is Plane } }
        .reduce { a, b -> a.filter(b::contains) }.singleOrNull() ?: return this
    val sides = picked.filter { it.curve is Line }.mapNotNull { body.facesOn(it).singleOrNull { face -> face !== flat } }
    return sides.map { facing(flat, it) }.distinct().singleOrNull() ?: this
}
