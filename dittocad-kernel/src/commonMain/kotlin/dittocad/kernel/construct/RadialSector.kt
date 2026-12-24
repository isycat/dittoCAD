package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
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

    fun moved(distance: Double): Body {
        if (smooth.size != 2 || smooth.any { it.curve !is Line }) unmet()
        val alone = Booleans.intersect(body, sector(distance), tolerance).orFail()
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

    /** [made] with each piece the faces at the ends run on in joined to its face, however loosely a file drew that. */
    private fun joined(made: Body): Body =
        Body(Simplifier(tolerance, across = { a, b -> a.origins.any { it in b.origins } }, bySurface = true).run(made.faces))

    /**
     * [made] without the scraps the move cut loose, as a prong whose root the face grew through: the part is the piece the
     * face stays on. Where that is not the largest of the pieces, the move cut the part in two and is not made.
     */
    private fun whole(made: Body): Body {
        val was = body.faces.mapTo(LinkedHashSet()) { it.name }
        val cut = made.shells.filter { shell -> shell.any { it.name == face.name || it.name !in was } }
        if (cut.size < 2) return made
        val kept = cut.filter { shell -> shell.any { it.name == face.name } }.singleOrNull() ?: unmet()
        val scraps = cut.filter { it !== kept }
        if (scraps.any { Body(it).properties.volume >= Body(kept).properties.volume }) unmet()
        return Body(made.faces - scraps.flatten().toSet())
    }

    private fun sector(distance: Double): Body {
        val axis = round.frame
        val turns = smooth.map { edge -> (edge.midpoint - axis.origin).let { atan2(it dot axis.y, it dot axis.x) } }
        val middle = ((face.edges - smooth).first().midpoint - axis.origin).let { atan2(it dot axis.y, it dot axis.x) }
        // Either way round from one side to the other: the one with the face's middle in it.
        val (from, turn) = listOf(turns[0] to wrap(turns[1] - turns[0]), turns[1] to wrap(turns[0] - turns[1]))
            .map { (at, by) -> at to if (by < 0) by + 2 * PI else by }
            .firstOrNull { (at, by) -> positive(middle - at) < by } ?: unmet()
        // Room for the face to move in and for its neighbours to run on past it.
        val room = 2 * abs(distance)
        val inner = maxOf(round.radius - room, round.radius / 2)
        val heights = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
            .map { (it - axis.origin) dot axis.z }
        val (low, high) = heights.min() - room to heights.max() + room
        val x = axis.x * cos(from) + axis.y * sin(from)
        val frame = Frame(axis.origin + axis.z * low + x * inner, x, axis.z)
        val profile = Profile.rectangle(round.radius + room - inner, high - low)
        return Solids.revolve(profile, frame, Axis2(Vec2(-inner, 0.0), Vec2(0.0, 1.0)), turn, "${face.name.value}~step", tolerance).orFail()
    }

    private fun wrap(a: Double): Double = positive(a + PI) - PI

    private fun positive(a: Double): Double = ((a % (2 * PI)) + 2 * PI) % (2 * PI)
}
