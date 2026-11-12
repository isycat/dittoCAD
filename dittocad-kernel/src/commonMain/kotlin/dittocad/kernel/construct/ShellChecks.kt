package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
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
        val facesOf = facesOfEdges(body)
        val nothing = { face: Face ->
            fail(
                FailureKind.INVALID_INPUT,
                "walls this thick leave nothing behind ${face.name} to open it into",
                faces = listOf(face.name),
                remedy = "use thinner walls",
            )
        }
        stays.firstOrNull { nothingBehind(it, facesOf, move) }?.let(nothing)
        val hollow = Resurfacing(body, move, tolerance, { FaceName("$name.${it.value}") }).result()
        // The faces beside it may close the hollow below it between them, as three chamfers' walls over a small top.
        stays.firstOrNull { hollow.faceNamed(FaceName("$name.${it.name.value}")) == null }?.let(nothing)
        wallsCrossing(hollow)?.let { (at, one, other) ->
            val walls = listOf(one, other).map { FaceName(it.name.value.removePrefix("$name.")) }
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                Message.say("walls {} thick run into each other: the wall behind ${walls[0]} meets ", Length(thickness)) +
                    "the wall behind ${walls[1]}, and a shell whose walls merge is not built yet",
                listOf(at),
                walls,
                Message.of("use thinner walls"),
            )
        }
        return hollow
    }

    /**
     * Whether nothing is left behind [face], a flat face that stays where it is, to open a hollow through: none of
     * the faces beside it, moved as [move] moves them, still reaches its plane within the walls' thickness of it. A
     * cone that narrows towards a small flat top comes to its point below that top once it has moved in further than
     * the top is wide.
     */
    private fun nothingBehind(face: Face, facesOf: Map<Edge, List<Face>>, move: SurfaceMove): Boolean {
        val reach = Vec3(thickness, thickness, thickness)
        val near = Aabb(face.bounds.min - reach, face.bounds.max + reach)
        val beside = face.edges.flatMap { edge -> facesOf.getValue(edge).filter { it !== face } }.distinct()
        return beside.none { wall ->
            val met = intersect(face.surface, move.surfaceOf(wall), tolerance, near) as? SurfaceIntersection.Curves
            met?.curves.orEmpty().isNotEmpty()
        }
    }

    /**
     * Where two walls of [hollow] run into each other: a point of a flat face of it where two of its edges cross, and
     * the faces that meet the flat one along those edges. A hole's wall moved out and a side's moved in pass through
     * each other so once the walls between them are thicker than half the gap. Null where no two cross.
     */
    private fun wallsCrossing(hollow: Body): Triple<Vec3, Face, Face>? {
        val facesOf = facesOfEdges(hollow)
        val other = { edge: Edge, face: Face -> facesOf.getValue(edge).first { it !== face } }
        return hollow.faces.filter { it.surface is Plane }.firstNotNullOfOrNull { face ->
            face.edges.firstNotNullOfOrNull { first ->
                face.edges.filter { second -> second !== first && ends(first).none { it in ends(second) } }.firstNotNullOfOrNull { second ->
                    crossing(first, second, other(second, face))?.let { Triple(it, other(first, face), other(second, face)) }
                }
            }
        }
    }

    private fun ends(edge: Edge) = listOf(edge.startVertex, edge.endVertex)

    /**
     * A point where [first] passes through [wall] on [second], the edge [wall] ends on: within both edges, and from
     * one side of the wall to the other, which a touch is not.
     */
    private fun crossing(first: Edge, second: Edge, wall: Face): Vec3? {
        val step = (first.end - first.start) * STEP
        val side = { at: Double -> wall.surface.signedDistance(first.curve.point(at)) }
        return curveSurfaceContact(first.curve, first.start, first.end, wall.surface, tolerance).parameters.firstNotNullOfOrNull { at ->
            val point = first.curve.point(at)
            val along = second.parameterOf(point)
            val margin = (second.end - second.start) * STEP
            val within = at - first.start > step && first.end - at > step &&
                second.curve.point(along).distanceTo(point) <= tolerance.linear * ON &&
                (second.isClosed || (along - second.start > margin && second.end - along > margin))
            point.takeIf { within && side(at - step) * side(at + step) < 0.0 }
        }
    }

    private companion object {
        /** How far from a crossing an edge is looked along, as a share of its span, to tell a crossing from a touch. */
        const val STEP = 1e-4

        /** How near an edge a crossing point lies to count as on it, in tolerances. */
        const val ON = 100.0
    }
}
