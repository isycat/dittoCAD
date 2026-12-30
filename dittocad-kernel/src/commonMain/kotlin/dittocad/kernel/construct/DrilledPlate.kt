package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class DrilledPlate(
    private val body: Body,
    private val wall: Double,
    private val asked: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun hollow(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        val support = slot.surface is Cone || slot.surface is Cylinder
        if (slot.forward || !support || slot.edges.count { it.curve is Circle } != 2) return null
        return outcomeOf { made(slot, name, asked.over(body)) }.orNull()
    }

    private fun made(slot: Face, name: String, fit: Tolerance): Body? {
        val way = PlateOpening(wall, fit, neighbours, "$name.opening").through(slot) ?: return null
        val part = reachable(slot) { neighbours(it).toList() }.toSet()
        val rows = PlateHoles(wall, fit, neighbours)
        val hollow = rows.cavity(part, slot, name, way) ?: return null
        val opened = Booleans.union(hollow, way, fit).orFail()
        return cut(part, opened, fit)
    }

    private fun cut(part: Set<Face>, opened: Body, fit: Tolerance): Body? {
        if (BodyCheck.findings(opened, fit).isNotEmpty()) return null
        if (body.facesMeeting(opened.bounds, fit.linear).any { it !in part }) return null
        val made = Booleans.subtract(Body(part.toList()), opened, fit).orFail()
        val left = made.faces.toSet()
        val replaced = part.filterNot { it in left }.associateWith { emptyList<Face>() }
        val added = left.filterNot { it in part }
        return carriedBody(body, replaced, added).takeIf { !made.isEmpty && BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

private class PlateHoles(private val wall: Double, private val fit: Tolerance, private val neighbours: (Face) -> Set<Face>) {
    private class Row(val bores: List<Face>, val rims: Set<Face>, val caps: Set<Face>)

    fun cavity(part: Set<Face>, slot: Face, name: String, way: Body): Body? {
        val rows = found(part)
        val joined = rows.any { it.bores.size > 1 }
        val gone = rows.flatMap { it.bores + it.rims }.toSet()
        val ends = rows.flatMap { it.caps }.toSet()
        if (!joined || slot in gone || !complete(gone, ends)) return null
        val bores = tools(rows, name) ?: return null
        return bores.takeIf { it.facesMeeting(way.bounds, fit.linear).isEmpty() }?.let {
            hollow(filled(part, gone), it, name)
        }
    }

    private fun hollow(base: Body, bores: Body, name: String): Body {
        val move = OffsetMove({ -wall }, fit, true)
        val inside = ShellChecks(wall, fit).hollow(base, emptyList(), move, name)
        return Booleans.subtract(inside, bores, fit).orFail()
    }

    private fun found(part: Collection<Face>): List<Row> = buildList {
        val seen = mutableSetOf<Face>()
        for (face in part) {
            if (face in seen || face.forward || face.surface !is Cylinder) continue
            val strip = reachable(face) { neighbours(it).filter { side -> !side.forward && side.surface is Cylinder } }
            seen.addAll(strip)
            row(strip)?.let(::add)
        }
    }

    private fun row(strip: List<Face>): Row? {
        val rims = strip.flatMap(neighbours).toSet() - strip.toSet()
        if (mouths(strip, rims)) return Row(strip, emptySet(), rims)
        if (rims.any { it.surface !is Cone && it.surface !is Torus }) return null
        return collared(strip, rims)
    }

    private fun collared(strip: List<Face>, rims: Set<Face>): Row? {
        val caps = rims.associateWith { face -> neighbours(face).singleOrNull { it.surface is Plane } }
        val ends = caps.values.filterNotNull().toSet()
        if (ends.size != 2 || rims.size != 2 * strip.size) return null
        val all = strip.all { bore ->
            val collars = neighbours(bore).filter { it in rims }
            val matched = collars.map { caps[it] }.toSet() == ends
            matched && collars.all { edge -> caps[edge]?.let { gone(bore, edge, it) } == true }
        }
        return if (all) Row(strip, rims, ends) else null
    }

    private fun mouths(strip: List<Face>, ends: Set<Face>): Boolean {
        if (ends.size != 2 || strip.size == 1) return false
        val axis = (strip.first().surface as Cylinder).frame.z
        val square = ends.all { face ->
            val plane = face.surface as? Plane
            plane != null && (axis cross plane.frame.z).length <= fit.angular
        }
        return square && strip.all { neighbours(it).containsAll(ends) }
    }

    private fun gone(face: Face, rim: Face, cap: Face): Boolean {
        val bore = face.surface as Cylinder
        val plane = cap.surface as Plane
        val axis = bore.frame.z
        val normal = cap.normalAt(plane.frame.origin)
        if ((axis cross normal).length > fit.angular) return false
        return when (val s = rim.surface) {
            is Torus -> {
                val on = bore.frame.offAxis(s.frame.origin) <= fit.linear && (axis cross s.frame.z).length <= fit.angular
                val end = abs(((plane.frame.origin - s.frame.origin) dot normal) - s.minor) <= fit.linear
                val touches = abs(s.major - s.minor - bore.radius) <= fit.linear
                val tangent = on && end && touches
                rim.forward && tangent && s.minor < wall
            }
            is Cone -> {
                val centre = bore.frame.origin + normal * (((plane.frame.origin - bore.frame.origin) dot normal) - wall)
                val point = centre + bore.frame.x * (bore.radius + wall)
                val distance = s.signedDistance(point) * if (rim.forward) 1.0 else -1.0
                face.edges.all { it.isClosed } && distance <= -wall + fit.linear
            }
            else -> false
        }
    }

    private fun complete(gone: Set<Face>, ends: Set<Face>): Boolean {
        val known = gone + ends
        val edges = gone.flatMap { it.edges }.toSet()
        val bounded = gone.all { neighbours(it).all { next -> next in known } }
        return bounded && ends.all { face ->
            val retained = face.loops.any { loop -> loop.coedges.none { it.edge in edges } }
            retained && face.loops.all { loop ->
                loop.coedges.all { it.edge in edges } || loop.coedges.none { it.edge in edges }
            }
        }
    }

    // The vanished rims leave the opposite caps whole until the widened holes cut through them again.
    private fun filled(part: Set<Face>, gone: Set<Face>): Body {
        val borders = gone.flatMap { it.edges }.toSet()
        val capped = part.filterNot { it in gone }.map { f ->
            val loops = f.loops.filterNot { it.coedges.first().edge in borders }
            if (f.loops.size == loops.size) f else f.withLoops(loops)
        }
        return Body(capped)
    }

    private fun tools(rows: List<Row>, name: String): Body? {
        val builder = DrillRow(fit, wall)
        val cutters = rows.mapIndexed { i, row -> builder.through(row.bores, "$name.drill$i", row.caps) ?: return null }
        val boxes = BoxTree(cutters.map { it.bounds })
        val isolated = cutters.all { boxes.overlapping(it.bounds, fit.linear).size == 1 }
        return if (isolated) Body(cutters.flatMap { it.faces }) else null
    }
}

internal class DrillRow(private val fit: Tolerance, private val wall: Double) {
    fun through(faces: List<Face>, name: String, caps: Set<Face>): Body? {
        val bore = faces.first().surface as Cylinder
        val frame = bore.frame
        val heights = caps.map { cap ->
            val at = (cap.surface as Plane).frame.origin
            ((at - frame.origin) dot frame.z) to (cap.normalAt(at) dot frame.z)
        }.sortedBy { it.first }
        val (low, high) = heights
        if (low.second >= 0.0 || high.second <= 0.0) return null
        return cutter(faces, name, low.first, high.first)
    }

    fun cutter(faces: List<Face>, name: String, bottom: Double, top: Double): Body? {
        val bore = faces.first().surface as Cylinder
        val frame = bore.frame
        val common = faces.map { it.surface as Cylinder }.all {
            abs(bore.radius - it.radius) <= fit.linear && (frame.z cross it.frame.z).length <= fit.angular
        }
        if (!common) return null
        val centres = faces.map {
            val p = frame.toLocal((it.surface as Cylinder).frame.origin)
            Vec2(p.x, p.y)
        }
        val outline = outline(centres, bore, faces) ?: return null
        val base = frame.copy(origin = frame.origin + frame.z * bottom)
        return Solids.extrude(Profile(outline), base, top - bottom, name, fit).orNull()
    }

    private fun outline(centres: List<Vec2>, bore: Cylinder, faces: List<Face>): ProfileLoop? {
        val radius = bore.radius
        val first = centres.first()
        if (centres.size == 1) return ProfileLoop.Round(first, radius + wall)
        val away = centres.maxBy { it.distanceTo(first) } - first
        if (away.length <= fit.linear) return null
        val way = away * (1.0 / away.length)
        val collinear = centres.all { abs((it - first) cross way) <= fit.linear }
        val ordered = centres.sortedBy { it dot way }
        val points = ordered.filterIndexed { i, p -> i == 0 || p.distanceTo(ordered[i - 1]) > fit.linear }
        val neighbours = points.zipWithNext().all { (a, b) -> a.distanceTo(b) < 2 * radius - fit.linear }
        val along = bore.frame.x * way.x + bore.frame.y * way.y
        val levels = points.map { it dot way }
        val visible = DrillFlanks(bore, along, levels, fit)
        return if (collinear && neighbours && visible.complete(faces)) perimeter(points, radius + wall) else null
    }

    // Between two consecutive bisectors the nearest centre gives both exposed arcs of the row.
    private fun perimeter(centres: List<Vec2>, radius: Double): ProfileLoop.Path {
        val stops = centres.zipWithNext().map { (a, b) ->
            val arm = (b - a) * 0.5
            val middle = a + arm
            val half = sqrt(radius * radius - (arm dot arm))
            val reach = Vec2(-arm.y, arm.x) * (half / arm.length)
            middle - reach to middle + reach
        }
        val points = stops.map { it.first } + stops.asReversed().map { it.second }
        val arcs = centres.drop(1) + centres.asReversed().drop(1)
        val ends = points.drop(1) + points.first()
        return ProfileLoop.Path(points.first(), arcs.zip(ends) { centre, to -> Segment.ArcTo(to, centre, true) })
    }
}

private class DrillFlanks(
    private val bore: Cylinder,
    private val along: Vec3,
    private val centres: List<Double>,
    private val fit: Tolerance,
) {
    private val across = bore.frame.z cross along
    private val cuts = centres.zipWithNext().map { (a, b) -> (a + b) / 2 }

    private fun level(p: Vec3) = (p - bore.frame.origin) dot along

    private class Flank(val index: Int, val side: Double)

    fun complete(faces: List<Face>): Boolean {
        if (faces.size != 2 * cuts.size) return false
        val arcs = faces.mapNotNull(::exposed).groupBy { it.index }
        return centres.indices.all { i ->
            val same = arcs[i].orEmpty()
            when (i) {
                0, centres.lastIndex -> same.size == 1
                else -> same.size == 2 && same.first().side * same.last().side < 0.0
            }
        }
    }

    // Only the arc in its centre's interval belongs to the union. The opposite arc would bound a lens.
    private fun exposed(face: Face): Flank? {
        val x = level((face.surface as Cylinder).frame.origin)
        val index = centres.binarySearch { if (it < x - fit.linear) -1 else 1 }.inv()
        val at = centres.getOrNull(index) ?: return null
        val rim = face.edges.firstOrNull { it.curve is Circle } ?: return null
        val p = rim.midpoint
        val low = cuts.getOrNull(index - 1) ?: Double.NEGATIVE_INFINITY
        val high = cuts.getOrNull(index) ?: Double.POSITIVE_INFINITY
        val outside = level(p) > low + fit.linear && level(p) < high - fit.linear
        val match = abs(x - at) <= fit.linear && full(rim, low, high)
        return if (match && outside) Flank(index, (p - bore.frame.origin) dot across) else null
    }

    private fun full(rim: Edge, low: Double, high: Double): Boolean {
        val left = if (low.isFinite()) low else high
        val right = if (high.isFinite()) high else low
        val a = level(rim.startVertex.position)
        val b = level(rim.endVertex.position)
        return abs(minOf(a, b) - left) <= fit.linear && abs(maxOf(a, b) - right) <= fit.linear
    }
}

private class PlateOpening(
    private val wall: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face>,
    private val name: String,
) {
    fun through(slot: Face): Body? {
        val ends = slot.edges.filterNot { it.curve is Circle }
        if (ends.size != 2 || !ends.all { smooth(slot, it) }) return null
        return when (slot.surface) {
            is Cylinder -> boreSector(slot)
            is Cone -> bevelSector(slot)
            else -> null
        }
    }

    private fun smooth(slot: Face, edge: Edge): Boolean {
        val flank = neighbours(slot).singleOrNull { it.surface is Plane && it.hasEdge(edge) } ?: return false
        val at = edge.midpoint
        return (slot.normalAt(at) - flank.normalAt(at)).length <= fit.angular
    }

    private fun boreSector(slot: Face): Body? {
        val hole = slot.surface as Cylinder
        val rolls = neighbours(slot).filter { it.surface is Torus }
        val lip = rolls.singleOrNull { it.forward }?.surface as? Torus ?: return null
        val inner = rolls.singleOrNull { !it.forward } ?: return null
        return slot.edges.singleOrNull { inner.hasEdge(it) }?.let { throughLip(hole, lip, inner.surface as Torus, it) }
    }

    // The shifted mouth plane and the start of the floor round bound the open length of the wall.
    private fun throughLip(hole: Cylinder, lip: Torus, floor: Torus, arc: Edge): Body? {
        val corner = arc.curve as? Circle ?: return null
        val gap = lip.frame.origin - corner.frame.origin
        val length = gap.length + lip.minor - wall
        val paired = lip.minor < wall && hole.radius > wall && length > fit.linear
        if (!paired || !tangent(hole, lip, floor)) return null
        // Stop on the offset bore. Going farther can cut through the wall opposite the opening.
        return sector(arc, hole.radius - wall, hole.radius + wall, gap.normalized() * length)
    }

    private fun tangent(hole: Cylinder, lip: Torus, floor: Torus): Boolean {
        val centred = listOf(lip, floor).all { ring ->
            hole.frame.offAxis(ring.frame.origin) <= fit.linear && (hole.frame.z cross ring.frame.z).length <= fit.angular
        }
        val outer = abs(lip.major - lip.minor - hole.radius) <= fit.linear
        val inner = abs(floor.major + floor.minor - hole.radius) <= fit.linear
        return centred && outer && inner
    }

    private fun bevelSector(slot: Face): Body? {
        val face = neighbours(slot).singleOrNull { it.surface is Cylinder && !it.forward } ?: return null
        val arc = slot.edges.singleOrNull { face.hasEdge(it) } ?: return null
        val top = neighbours(slot).singleOrNull { it.surface is Plane && it.loops.size > 1 }
        return top?.let { pastBevel(slot, arc, face.surface as Cylinder, it) }
    }

    // At a bevel as deep as the wall, the displaced end plane reaches the bevel's original inner edge.
    private fun pastBevel(slot: Face, arc: Edge, cylinder: Cylinder, top: Face): Body? {
        val c = arc.curve as? Circle ?: return null
        val rim = slot.edges.singleOrNull { top.hasEdge(it) }?.curve as? Circle ?: return null
        val plane = top.surface as Plane
        val inward = -top.normalAt(plane.frame.origin)
        val cap = plane.frame.origin + inward * wall
        val flush = abs((cap - c.frame.origin) dot inward) <= fit.linear
        val square = (inward cross cylinder.frame.z).length <= fit.angular
        val even = abs(rim.radius - cylinder.radius - wall) <= fit.linear
        return if (flush && square && even) sector(arc, cylinder.radius + wall, cylinder.radius + wall + wall, inward * wall) else null
    }

    private fun Face.hasEdge(edge: Edge): Boolean = loops.any { loop -> loop.coedges.any { it.edge == edge } }

    private fun sector(arc: Edge, inner: Double, outer: Double, by: Vec3): Body? {
        val c = arc.curve as Circle
        val offset = if ((c.frame.z dot by) > 0) Vec3.ZERO else by
        val frame = c.frame.copy(origin = c.frame.origin + offset)
        val centre = Vec2(0.0, 0.0)
        fun point(r: Double, a: Double) = Vec2(r * cos(a), r * sin(a))
        val start = point(inner, arc.start)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(point(outer, arc.start)),
                Segment.ArcTo(point(outer, arc.end), centre, true),
                Segment.LineTo(point(inner, arc.end)),
                Segment.ArcTo(start, centre, false),
            ),
        )
        return Solids.extrude(Profile(path), frame, by.length, name, fit).orNull()
    }
}
