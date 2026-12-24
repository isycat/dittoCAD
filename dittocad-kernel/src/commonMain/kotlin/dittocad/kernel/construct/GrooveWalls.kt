package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs

internal class GrooveWalls(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private val triangle = 3
    private val quadrilateral = 4

    private class End(val cap: Face, val base: Edge, val mouth: Face, val sides: List<Face>)

    fun wall(body: Body, seed: Face, thickness: Double): Pair<List<Face>, Body>? {
        val first = start(seed)?.let(::end) ?: return null
        val second = opposite(first) ?: return null
        val walls = first.sides + listOf(first.cap, second.cap)
        val complete = seed in walls && walls.distinct().size == walls.size
        val ridge = first.sides.first().edges.singleOrNull { it in first.sides.last().edges } ?: return null
        val cut = ridge.takeIf { complete }?.let { prism(first, second, it, thickness) } ?: return null
        val local = walls + first.mouth
        val clear = GrooveClearance(cut, fit)
        return (walls to cut).takeIf { body.facesMeeting(cut.bounds, fit.linear).all { it in local || clear.misses(it) } }
    }

    private fun polygon(face: Face, count: Int): Boolean {
        if (face.name in open || face.surface !is Plane) return false
        val loop = face.loops.singleOrNull() ?: return false
        return loop.coedges.size == count && loop.coedges.all { it.edge.curve is Line }
    }

    private fun mate(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

    private fun start(face: Face): Face? = when {
        polygon(face, triangle) -> face
        polygon(face, quadrilateral) -> face.edges.firstNotNullOfOrNull { edge -> mate(face, edge)?.takeIf { polygon(it, triangle) } }
        else -> null
    }

    private fun end(cap: Face): End? {
        val across = cap.edges.associateWith { mate(cap, it) ?: return null }
        val base = across.entries.singleOrNull { !polygon(it.value, quadrilateral) } ?: return null
        val face = base.value
        if (face.name in open || face.surface !is Plane || face.loops.size < 2) return null
        return End(cap, base.key, face, (across - base.key).values.toList())
    }

    private fun opposite(first: End): End? {
        val side = first.sides.first()
        val cap = side.edges.mapNotNull { mate(side, it) }.singleOrNull { it !== first.cap && polygon(it, triangle) } ?: return null
        val other = end(cap) ?: return null
        val same = first.mouth === other.mouth && first.sides.toSet() == other.sides.toSet()
        return other.takeIf { same && first.sides.all { wall -> wall.edges.count { mate(wall, it) === first.mouth } == 1 } }
    }

    private fun out(face: Face): Vec3 {
        val z = (face.surface as Plane).frame.z
        return if (face.forward) z else -z
    }

    private fun prism(first: End, second: End, edge: Edge, thickness: Double): Body? {
        val axis = out(first.cap)
        val aligned = (axis + out(second.cap)).length <= fit.angular
        val p = edge.startVertex.position
        val q = edge.endVertex.position
        val start = if (((q - p) dot axis) > 0.0) p else q
        val direction = (q - p).normalized()
        val normal = out(first.mouth)
        if (!aligned || (direction cross axis).length > fit.angular || abs(axis dot normal) > fit.angular) return null
        val frame = Frame.fromZ(start - axis * thickness, axis, -normal)
        val depth = (first.base.midpoint - start) dot normal
        val section = profile(first.sides, frame, depth, thickness) ?: return null
        return Solids.extrude(section, frame, p.distanceTo(q) + 2 * thickness, "shell.groove", fit).orNull()
    }

    private fun profile(sides: List<Face>, frame: Frame, depth: Double, wall: Double): Profile? {
        val (a, b) = sides.map(::out)
        val divisor = 1.0 + (a dot b)
        if (depth <= fit.linear || divisor <= fit.angular * fit.angular) return null
        val apex = (a + b) * (-wall / divisor)
        val tip = Vec2(apex dot frame.x, apex dot frame.y)
        val (left, right) = listOf(a, b).map { foot(it, frame, depth, wall) ?: return null }
        return if (left.y * right.y < 0.0) Profile.polygon(listOf(left, right, tip)) else null
    }

    private fun foot(normal: Vec3, frame: Frame, depth: Double, wall: Double): Vec2? {
        val x = normal dot frame.x
        val y = normal dot frame.y
        if (x >= -fit.angular || abs(y) <= fit.angular || abs(normal dot frame.z) > fit.angular) return null
        return Vec2(-depth, (depth * x - wall) / y)
    }
}

private class GrooveClearance(private val tool: Body, private val fit: Tolerance) {
    private val points = tool.vertices.map { it.position }
    private val axes = tool.faces.map { (it.surface as Plane).frame.z }

    fun misses(face: Face): Boolean = when (val surface = face.surface) {
        is Plane -> axes.any { axis ->
            val span = face.spanAlong(axis) ?: return@any false
            points.all { (it dot axis) < span.start - fit.linear } || points.all { (it dot axis) > span.endInclusive + fit.linear }
        }
        is Cone -> outsideCone(surface, fit.linear + face.reach)
        is BSplineSurface -> !face.tiled && surface.weights?.any { row -> row.any { it <= 0.0 } } != true &&
            surface.spans.all { beyond(it, fit.linear + face.reach) }
        else -> false
    }

    private fun beyond(patch: SpanPatch, gap: Double): Boolean {
        val box = patch.hull()
        if (!box.overlaps(tool.bounds, gap)) return true
        val extent = (box.max - box.min) / 2.0
        if (axes.any { separates(it, box.center, extent, gap) }) return true
        val (u, v) = patch.netLengths()
        return if (maxOf(u, v) <= gap) {
            false
        } else {
            val (a, b) = patch.halved(u > v)
            beyond(a, gap) && beyond(b, gap)
        }
    }

    private fun separates(axis: Vec3, center: Vec3, extent: Vec3, gap: Double): Boolean {
        val reach = abs(axis.x) * extent.x + abs(axis.y) * extent.y + abs(axis.z) * extent.z + gap
        val at = center dot axis
        return points.all { (it dot axis) > at + reach } || points.all { (it dot axis) < at - reach }
    }

    private fun outsideCone(cone: Cone, gap: Double): Boolean {
        if (points.all { cone.signedDistance(it) < -gap }) return true
        val uv = cone.parameters(tool.bounds.center)
        val anchor = cone.point(uv)
        val normal = cone.normal(uv)
        return points.all { ((it - anchor) dot normal) > gap }
    }
}
