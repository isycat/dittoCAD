package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A round [face] of [body] moved where it runs on smoothly past its two straight sides and meets other faces at an angle
 * at its ends. It steps off the faces it ran on into, and the faces at its ends run on to meet it, as round any face
 * moved: the part between the planes through its axis and its sides is moved alone, where those sides are sharp, and laid
 * back into the part.
 */
internal class RadialSector(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val round = face.surface as? Cylinder ?: unmet()

    /** The sides [face] runs on smoothly past. */
    private val smooth = face.edges.filter { edge ->
        body.facesOn(edge).singleOrNull { it !== face }?.let { smoothAlong(edge, face, it, tolerance.over(body)) } == true
    }

    /** How far [face] reaches along its axis. */
    private val span = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
        .map(::height).let { it.min()..it.max() }

    fun moved(distance: Double): Body {
        if (smooth.size != 2 || smooth.any { it.curve !is Line }) unmet()
        // Room for the face to move in and for its neighbours to run on past it.
        val room = 2 * abs(distance)
        val radii = maxOf(round.radius - room, round.radius / 2)..round.radius + room
        val alone = Booleans.intersect(body, sector(radii, span.start - room..span.endInclusive + room), tolerance).orFail()
        val moved = FaceMoves.moved(alone, face.name, distance, tolerance) { true }
        // The faces at the ends run on to meet the face, and none is made up between them.
        val had = alone.faces.mapTo(LinkedHashSet()) { it.name }
        if (moved.faces.any { made -> made.origins.none { it in had } }) unmet()
        // Only what the move adds or takes is laid on the part: the sector's own cuts through it are never traced again.
        val made = if (distance > 0.0) {
            Booleans.union(body, Booleans.subtract(moved, alone, tolerance).orFail(), tolerance).orFail()
        } else {
            Booleans.subtract(body, Booleans.subtract(alone, moved, tolerance).orFail(), tolerance).orFail()
        }
        return whole(joined(made))
    }

    /** Whether [made] has a face of its own across the axis, one that no face of the part runs on in. */
    fun closedAcross(made: Body): Boolean = made.facesSince(body).any { isNew(it) && across(it) }

    /** The body with [face] cut in by [distance] and run on past its ends, out of the part or to a face across its way. */
    fun runOn(distance: Double): Body {
        val ends = face.edges - smooth.toSet()
        val besides = ends.associateWith { edge -> body.facesOn(edge).singleOrNull { it !== face } ?: unmet() }
        val cutIn = distance < 0.0 && !face.forward
        if (!cutIn || smooth.size != 2 || !besides.values.all(::across)) unmet()
        val radii = round.radius..round.radius - distance
        val whole = body.bounds.corners.map(::height).let { it.min() + distance..it.max() - distance }
        val alone = Booleans.intersect(body, sector(radii, whole), tolerance).orFail()
        val standing = besides.toList() + alone.faces.filterNot(::isNew).flatMap { at -> at.edges.map { it to at } }
        val (low, high) = listOf(-1.0, 1.0).map { way -> stop(standing, way) }
        val made = Booleans.subtract(body, sector(radii, (low ?: whole.start)..(high ?: whole.endInclusive)), tolerance).orFail()
        val cut = made.facesSince(body).singleOrNull { isNew(it) && it.surface is Cylinder } ?: unmet()
        if (closedAcross(made)) unmet()
        return made.withFaces(mapOf(cut to listOf(Face(cut.surface, cut.forward, cut.loops, face.name, face.origins))))
    }

    /** The height of the first face of [standing] past the end of [face] that faces back at it, going [way] along the axis. */
    private fun stop(standing: List<Pair<Edge, Face>>, way: Double): Double? {
        val end = if (way > 0.0) span.endInclusive else span.start
        val back = standing.filter { (edge, at) ->
            (height(edge.midpoint) - end) * way >= -tolerance.over(body).linear &&
                (at.normalAt(edge.midpoint) dot round.frame.z) * way < -tolerance.angular
        }
        val (edge, first) = back.minByOrNull { (edge, _) -> height(edge.midpoint) * way } ?: return null
        return if (across(first)) height(edge.midpoint) else unmet()
    }

    private fun isNew(made: Face): Boolean = body.faceCalled(made.name) == null && made.origins.none { body.faceCalled(it) != null }

    private fun across(at: Face): Boolean =
        (at.surface as? Plane)?.let { (it.frame.z cross round.frame.z).length <= tolerance.over(body).angular } == true

    /** [made] with each piece the faces at the ends run on in joined to its face, however loosely a file drew that. */
    private fun joined(made: Body): Body =
        Body(Simplifier(tolerance, across = { a, b -> a.origins.any { it in b.origins } }, bySurface = true).run(made.faces))

    /**
     * [made] without the scraps the move cut loose, as a prong whose root the face grew through: the part is the piece the
     * face stays on. Where that is not the largest of the pieces, the move cut the part in two and is not made.
     */
    private fun whole(made: Body): Body {
        if (made.shelledHeld.value.count < 2) return made
        val cut = made.shells.filter { shell -> shell.any { it.name == face.name || body.faceCalled(it.name) == null } }
        if (cut.size < 2) return made
        val kept = cut.filter { shell -> shell.any { it.name == face.name } }.singleOrNull() ?: unmet()
        val scraps = cut.filter { it !== kept }
        if (scraps.any { Body(it).properties.volume >= Body(kept).properties.volume }) unmet()
        return Body(made.faces - scraps.flatten().toSet())
    }

    private fun height(at: Vec3): Double = (at - round.frame.origin) dot round.frame.z

    /** All between the planes through the axis and the sides of [face] that lies within [radii] of the axis and [heights] along it. */
    private fun sector(radii: ClosedRange<Double>, heights: ClosedRange<Double>): Body {
        val axis = round.frame
        val turns = smooth.map { edge -> (edge.midpoint - axis.origin).let { atan2(it dot axis.y, it dot axis.x) } }
        val middle = ((face.edges - smooth).first().midpoint - axis.origin).let { atan2(it dot axis.y, it dot axis.x) }
        // Either way round from one side to the other: the one with the face's middle in it.
        val (from, turn) = listOf(turns[0] to wrap(turns[1] - turns[0]), turns[1] to wrap(turns[0] - turns[1]))
            .map { (at, by) -> at to if (by < 0) by + 2 * PI else by }
            .firstOrNull { (at, by) -> positive(middle - at) < by } ?: unmet()
        val inner = radii.start
        val x = axis.x * cos(from) + axis.y * sin(from)
        val frame = Frame(axis.origin + axis.z * heights.start + x * inner, x, axis.z)
        val profile = Profile.rectangle(radii.endInclusive - inner, heights.endInclusive - heights.start)
        return Solids.revolve(profile, frame, Axis2(Vec2(-inner, 0.0), Vec2(0.0, 1.0)), turn, "${face.name.value}~step", tolerance).orFail()
    }

    private fun wrap(a: Double): Double = positive(a + PI) - PI

    private fun positive(a: Double): Double = ((a % (2 * PI)) + 2 * PI) % (2 * PI)
}
