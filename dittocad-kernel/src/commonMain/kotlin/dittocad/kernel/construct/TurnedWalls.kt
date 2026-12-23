package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.hypot

// Where the sides of each tooth meet inside the shifted root, the hollow has a round wall under the whole band.
internal fun hollowUnderTeeth(body: Body, opening: FaceName?, wall: Double, name: String, asked: Tolerance): Body? {
    val face = opening?.let { body.faceCalled(it) } ?: return null
    val tolerance = asked.over(body)
    val axis = narrowOpening(face, wall, tolerance) ?: coveredFlank(face, wall, tolerance, body::facesBeside) ?: return null
    return TurnedWalls(body, axis, wall, tolerance).runs(face)
        ?.let { HollowSections(tolerance).loops(it) }
        ?.let { hollow(body, it, Frame(axis.origin, axis.x, axis.z), name, asked) }
}

private fun narrowOpening(face: Face, wall: Double, tolerance: Tolerance): Frame? {
    if (!face.forward || face.loops.size != 1 || face.edges.any { it.isClosed }) return null
    val axis = when (val surface = face.surface) {
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        else -> return null
    }
    val narrow = face.edges.any { edge ->
        val arc = edge.curve as? Circle
        arc != null && (arc.frame.z cross axis.z).length <= tolerance.angular && arc.radius * abs(edge.end - edge.start) < 2 * wall
    }
    return axis.takeIf { narrow }
}

internal fun coveredFlank(face: Face, wall: Double, fit: Tolerance, neighbours: (Face) -> Set<Face>): Frame? {
    val quadrilateral = face.surface is Plane && face.loops.size == 1 && face.edges.size == 4
    if (!quadrilateral) return null
    val root = neighbours(face).singleOrNull { it.forward && it.surface is Cylinder && it.edges.size == face.edges.size } ?: return null
    val axis = (root.surface as Cylinder).frame
    val rail = face.edges.singleOrNull { it in root.edges }
    return axis.takeIf { rail != null && coveredAlong(face, rail, it, wall, fit) }
}

private fun coveredAlong(face: Face, rail: Edge, axis: Frame, wall: Double, fit: Tolerance): Boolean {
    val line = rail.curve as? Line ?: return false
    val normal = face.normalAt(rail.midpoint)
    return (line.direction cross axis.z).length <= fit.angular && abs(normal dot axis.z) <= fit.angular &&
        withinWall(face, rail, normal, wall - fit.linear)
}

// The whole flank must lie within one wall of the finite edge it shares with the root.
private fun withinWall(face: Face, rail: Edge, normal: Vec3, limit: Double): Boolean {
    val p = rail.startVertex.position
    val end = rail.endVertex.position - p
    if (end.length == 0.0) return false
    val z = end.normalized()
    val x = (normal cross z).normalized()
    val span = face.spanAlong(z) ?: return false
    val past = maxOf(0.0, (p dot z) - span.start, span.endInclusive - (p dot z) - end.length)
    fun width(axis: Vec3): Double {
        val extent = face.spanAlong(axis) ?: return Double.POSITIVE_INFINITY
        return maxOf((p dot axis) - extent.start, extent.endInclusive - (p dot axis))
    }
    return hypot(hypot(width(x), width(z cross x)), past) < limit
}

private fun hollow(body: Body, loops: List<List<Vec2>>, half: Frame, name: String, asked: Tolerance): Body? {
    val centre = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    return outcomeOf {
        val pieces = loops.mapIndexed { i, points ->
            Solids.revolve(Profile.polygon(points), half, centre, TWO_PI, "$name.$i", asked).orFail()
        }
        Booleans.subtract(body, Body(pieces.flatMap { it.faces }), asked).orFail()
    }.orNull()
}

internal data class RadialLine(val radius: Double, val slope: Double) {
    fun at(height: Double): Double = radius + slope * height

    fun meeting(other: RadialLine): Double = (other.radius - radius) / (slope - other.slope)
}

internal class WallRun(val low: Double, val high: Double, val line: RadialLine, val outer: Boolean)

private class TurnedWalls(
    private val body: Body,
    private val axis: Frame,
    private val thickness: Double,
    private val tolerance: Tolerance,
) {
    private val error = tolerance.linear
    private val bands = mutableMapOf<Pair<Face, Face>, WallRun>()

    private fun height(p: Vec3) = (p - axis.origin) dot axis.z

    private fun aligned(f: Frame) = (f.z cross axis.z).length <= tolerance.angular

    private fun coaxial(f: Frame) = aligned(f) && axis.offAxis(f.origin) <= error

    private fun square(face: Face) = (face.surface as? Plane)?.let { aligned(it.frame) } == true

    private fun along(face: Face) = (face.surface as? Plane)?.let { abs(it.frame.z dot axis.z) <= tolerance.angular } == true

    private fun ring(edge: Edge) = (edge.curve as? Circle)?.let { coaxial(it.frame) } == true

    private fun other(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    fun runs(opened: Face): List<WallRun>? {
        val pending = ArrayDeque<Face>()
        val seen = mutableSetOf(opened)
        val whole = mutableListOf<WallRun>()
        pending.add(opened)
        while (pending.isNotEmpty()) {
            val face = pending.removeFirst()
            val beside = body.facesBeside(face)
            val supported = when {
                square(face) -> face.edges.all { edge -> onCap(face, edge) }
                along(face) -> folds(face, beside)
                face.edges.size == 2 && face.edges.all { it.isClosed && ring(it) } -> entire(face)?.also { run ->
                    if (run.high > run.low + error) whole += run
                } != null
                face.surface is Cone -> endOfTooth(face, beside)
                face.surface is Cylinder -> root(face, beside)
                else -> false
            }
            if (!supported) return null
            beside.filterTo(pending) { seen.add(it) }
        }
        if (seen.size != body.faces.size || bands.isEmpty()) return null
        return whole + bands.values
    }

    private fun onCap(face: Face, edge: Edge): Boolean = ring(edge) || (edge.curve is Line && other(face, edge)?.let(::along) == true)

    private fun endOfTooth(face: Face, beside: Set<Face>): Boolean =
        face.forward && face.edges.size == beside.size && face.edges.count(::ring) == 1 && beside.count(::along) == 2 &&
            beside.count(::square) == 1 && beside.all { along(it) || square(it) } && coaxial((face.surface as Cone).frame)

    private fun root(face: Face, beside: Set<Face>): Boolean {
        val cylinder = face.surface as Cylinder
        if (!face.forward || !coaxial(cylinder.frame) || cylinder.radius <= thickness + error) return false
        val ends = face.edges.filter(::ring).sortedBy { height(it.midpoint) }
        val paired = ends.size == 2 && face.edges.size - ends.size == 2
        return paired && beside.count(::along) == 2 && beside.count(::square) == 2 && addBand(face, cylinder.radius - thickness, ends)
    }

    private fun addBand(face: Face, radius: Double, ends: List<Edge>): Boolean {
        val bottom = other(face, ends.first()) ?: return false
        val top = other(face, ends.last()) ?: return false
        val low = shifted(bottom, ends.first())
        val high = shifted(top, ends.last())
        return square(bottom) && square(top) && high > low + error &&
            abs(bands.getOrPut(bottom to top) { WallRun(low, high, RadialLine(radius, 0.0), true) }.line.radius - radius) <= error
    }

    private fun folds(face: Face, beside: Set<Face>): Boolean {
        val floor = beside.singleOrNull { it.surface is Cylinder } ?: return false
        val opposite = beside.singleOrNull(::along) ?: return false
        val ends = beside - floor - opposite
        return ends.size == 2 && face.edges.size == beside.size && ends.all { square(it) || it.surface is Cone } &&
            face.edges.singleOrNull { other(face, it) === opposite }?.let {
                foldsAt(it, face, opposite, (floor.surface as Cylinder).radius)
            } == true
    }

    private fun foldsAt(edge: Edge, face: Face, opposite: Face, radius: Double): Boolean {
        val line = edge.curve as? Line ?: return false
        val across = body.facesBeside(opposite).singleOrNull { it.surface is Cylinder } ?: return false
        return (line.direction cross axis.z).length <= tolerance.angular && abs((across.surface as Cylinder).radius - radius) <= error &&
            insideRoot(edge.midpoint, face, opposite, radius)
    }

    private fun insideRoot(tip: Vec3, face: Face, opposite: Face, radius: Double): Boolean {
        val a = face.normalAt(tip)
        val b = opposite.normalAt(tip)
        val divisor = 1.0 + (a dot b)
        if (divisor <= tolerance.angular || axis.offAxis(tip) <= radius + error) return false
        val shifted = tip - (a + b) * (thickness / divisor)
        return axis.offAxis(shifted) < radius - thickness - error
    }

    private fun support(face: Face): RadialLine? {
        val step = if (face.forward) -thickness else thickness
        return when (val surface = face.surface) {
            is Cylinder -> RadialLine(surface.radius + step, 0.0).takeIf { coaxial(surface.frame) }
            is Cone -> {
                if (!coaxial(surface.frame)) return null
                val m = surface.slope * (surface.frame.z dot axis.z)
                RadialLine(surface.radius - m * height(surface.frame.origin) + step * hypot(1.0, m), m)
            }
            else -> null
        }
    }

    private fun shifted(face: Face, edge: Edge) = height(edge.midpoint) - thickness * (face.normalAt(edge.midpoint) dot axis.z)

    private fun entire(face: Face): WallRun? {
        val line = support(face) ?: return null
        val ends = face.edges.sortedBy { height(it.midpoint) }
        val low = end(face, line, ends.first(), true) ?: return null
        val high = end(face, line, ends.last(), false) ?: return null
        return WallRun(low, high, line, face.forward)
    }

    private fun end(face: Face, line: RadialLine, edge: Edge, bottom: Boolean): Double? {
        val next = other(face, edge) ?: return null
        if (square(next)) return shifted(next, edge)
        return support(next)?.takeIf { abs(line.slope - it.slope) > tolerance.angular }
            ?.let { stoppedAtCap(next, edge, line.meeting(it), bottom) }
    }

    private fun stoppedAtCap(next: Face, edge: Edge, meeting: Double, bottom: Boolean): Double? {
        val opposite = next.edges.singleOrNull { it !== edge && ring(it) } ?: return null
        val cap = other(next, opposite) ?: return null
        return when {
            !square(cap) -> meeting
            bottom -> maxOf(shifted(cap, opposite), meeting)
            else -> minOf(shifted(cap, opposite), meeting)
        }
    }
}
