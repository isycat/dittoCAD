package dittocad.kernel.construct

import dittocad.kernel.check.EdgeCrossings
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.numbers.Message
import dittocad.numbers.Message.Size.Length

/**
 * A shell's hollow, with walls [thickness] thick, and what is asked of it before it is cut from the body, so that what
 * cannot be built is refused by name.
 */
internal class ShellChecks(private val thickness: Double, private val tolerance: Tolerance) {
    /**
     * [body] with its faces moved as [move] moves them, named after [name]: the hollow of a shell opened through the
     * flat faces [stays], which do not move. Refused where nothing is left behind one of those to open the hollow
     * through, and where two of the hollow's walls run into each other.
     */
    fun hollow(body: Body, stays: List<Face>, move: SurfaceMove, name: String): Body {
        val nothing = { face: Face ->
            fail(
                FailureKind.INVALID_INPUT,
                "walls this thick leave nothing behind ${face.name} to open it into",
                faces = listOf(face.name),
                remedy = "use thinner walls",
            )
        }
        stays.firstOrNull { nothingBehind(it, body, move) }?.let(nothing)
        // Walls that have run into each other may leave no sound body to look at: the move then says which two met.
        val hollow = when (val moved = outcomeOf { Resurfacing(body, move, tolerance, { FaceName("$name.${it.value}") }).result() }) {
            is Outcome.Done -> moved.value
            is Outcome.Failed -> moved.failure.takeIf { it.message.startsWith(WallCrossings.RUN_INTO) && it.faces.size == 2 }
                ?.let { merged(it.at, it.faces, name) } ?: throw FailureException(moved.failure)
        }
        // The faces beside it may close the hollow below it between them, as three chamfers' walls over a small top.
        stays.firstOrNull { hollow.faceNamed(FaceName("$name.${it.name.value}")) == null }?.let(nothing)
        WallCrossings(tolerance).of(hollow)?.let { merged(listOf(it.at), it.walls.map(Face::name), name) }
        return hollow
    }

    /** The refusal of a shell two of whose walls, the hollow's faces [walls], run into each other at [at]. */
    private fun merged(at: List<Vec3>, walls: List<FaceName>, name: String): Nothing {
        val behind = walls.map { FaceName(it.value.removePrefix("$name.")) }
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            Message.say("walls {} thick run into each other: the wall behind ${behind[0]} meets ", Length(thickness)) +
                "the wall behind ${behind[1]}, and a shell whose walls merge is not built yet",
            at,
            behind,
            Message.of("use thinner walls"),
        )
    }

    /**
     * Whether nothing is left behind [face], a flat face that stays where it is, to open a hollow through: none of
     * the faces beside it, moved as [move] moves them, still reaches its plane within the walls' thickness of it. A
     * cone that narrows towards a small flat top comes to its point below that top once it has moved in further than
     * the top is wide.
     */
    private fun nothingBehind(face: Face, body: Body, move: SurfaceMove): Boolean {
        val reach = Vec3(thickness, thickness, thickness)
        val near = Aabb(face.bounds.min - reach, face.bounds.max + reach)
        val beside = LinkedHashSet<Face>()
        for (edge in face.edges) {
            for (neighbour in body.facesOn(edge)) {
                if (neighbour !== face) beside.add(neighbour)
            }
        }
        return beside.none { wall ->
            val met = intersect(face.surface, move.surfaceOf(wall), tolerance, near) as? SurfaceIntersection.Curves
            met?.curves.orEmpty().isNotEmpty()
        }
    }
}

/**
 * Where two faces of a moved body run into each other, as two walls of a shell's hollow do once the walls between a
 * hole and a side are thicker than half the gap: told on a flat face of it, where two of its edges that share no
 * corner cross.
 */
internal class WallCrossings(private val tolerance: Tolerance) {
    /** The first crossing of two edges of a flat face of [body] ([EdgeCrossings]); null where no two cross. */
    fun of(body: Body): EdgeCrossings.Crossing? =
        EdgeCrossings(tolerance).of(body, body.faces.filter { it.surface is Plane })?.takeIf { it.walls.size == 2 }

    companion object {
        /** How a move is refused that makes two of a body's faces run into each other; the two are the failure's faces. */
        const val RUN_INTO = "faces moved so run into each other"
    }
}
