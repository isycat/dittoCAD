package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamed
import kotlin.math.sqrt

/**
 * The fillet of [radius] along a smooth run of inside [edges] at the foot of walls lower than the ball is wide: rolling
 * round the first of them, the ball goes over the walls of the others, so its one round, carried on until the part's own
 * faces cut it, is the fillet of them all. It is filled up to the flat face on top of the walls, which runs on over it.
 */
internal class OverLowWalls(
    private val body: Body,
    private val edges: List<Edge>,
    private val radius: Double,
    private val name: String,
    private val asked: Tolerance,
) {
    private val tolerance = asked.over(body)

    /** The solid so filled; null where the first wall is no such round, its fillet is parted, or an edge of the run is left. */
    fun made(): Body? {
        val picked = edges.first()
        val (floor, wall) = body.facesOn(picked).takeIf { it.size == 2 }?.sortedBy { it.surface !is Plane } ?: return null
        val height = heightOf(floor, wall, picked) ?: return null
        return footOf(floor, wall, picked)?.let { foot ->
            stillWanted()
            outcomeOf { filled(tool(foot, height, floor, wall), wall) }.orNull()?.takeIf(::isWhole)
        }
    }

    /** How high the flat face on top of [wall] stands over [floor], if that is lower than the ball touches the wall. */
    private fun heightOf(floor: Face, wall: Face, foot: Edge): Double? {
        val up = (floor.surface as? Plane)?.let { floor.normalAt(foot.midpoint) } ?: return null
        return wall.edges.filter { it !== foot }.flatMap(body::facesOn)
            .filter { it.surface is Plane && (it.normalAt(foot.midpoint) - up).length <= tolerance.angular }
            .map { ((it.surface as Plane).frame.origin - foot.midpoint) dot up }
            .singleOrNull { it > tolerance.linear && it < radius }
    }

    /** The circle [wall] stands on, its axis up from [floor], if it is a cylinder turned outward as nearly as the solid's own edges fit. */
    private fun footOf(floor: Face, wall: Face, edge: Edge): Circle? {
        val (start, middle, end) = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
        if (edge.isClosed || ((middle - start) cross (end - start)).length <= tolerance.linear * radius) return null
        val circle = circleThrough(start, middle, end)
        val upright = Frame.fromZ(circle.frame.origin, floor.normalAt(middle))
        val round = Face(Cylinder(upright, circle.radius), wall.forward, wall.loops, wall.name)
        val turnedOut = (wall.normalAt(middle) dot (middle - upright.origin)) > 0.0
        return Circle(upright, circle.radius).takeIf { turnedOut && round.strays.values.max() <= maxOf(tolerance.linear, body.fit) }
    }

    /** What lies under the ball rolled once round [foot], up to [height]. */
    private fun tool(foot: Circle, height: Double, floor: Face, wall: Face): Body {
        val path = foot.radius + radius
        val top = path - sqrt(height * (2 * radius - height))
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(path, 0.0)),
                    Segment.ArcTo(Vec2(top, height), Vec2(path, radius), counterclockwise = false),
                    Segment.LineTo(Vec2(0.0, height)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val turned = WholeRound.turned(outline, foot.frame, name, tolerance).orFail()
        val round = turned.faces.single { it.surface is Torus }.name
        val blend = FaceName(listOf(floor.name.value, wall.name.value).sorted().joinToString("|", "$name[", "]"))
        return turned.renamed { if (it == round) blend else it }
    }

    /** The solid with the one piece of [tool] outside it that stands against [wall]. */
    private fun filled(tool: Body, wall: Face): Body? = Booleans.subtract(tool, body, tolerance).orFail().shells.map { Body(it) }
        .singleOrNull { it.faceCalled(wall.name) != null }
        ?.let { Booleans.union(body, it, tolerance).orFail() }

    private fun isWhole(made: Body): Boolean = made.facesSince(body).count { it.name.value.startsWith("$name[") } == 1 &&
        edges.none { edge ->
            val m = edge.midpoint
            made.edgesMeeting(Aabb(m, m), tolerance.linear).any { it.distanceTo(m) <= tolerance.linear }
        } &&
        !made.showsCutter(body, name) && made.keepsOtherPieces(body, edges, asked) &&
        BodyCheck.wholeSince(made, listOf(body), asked.heldOn(body)) && !CarriedCut.hasNewShallowAngle(body, made)
}
