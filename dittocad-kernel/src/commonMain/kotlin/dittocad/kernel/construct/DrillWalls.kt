package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.abs
import kotlin.math.sign

internal class DrillWalls(
    private val body: Body,
    private val wall: Double,
    private val asked: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun hollow(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        val seat = seat(slot) ?: return null
        val frame = when (val surface = seat.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            else -> null
        }
        return frame?.let { outcomeOf { turned(slot, seat, DrillAxis(it, wall, asked.over(body)), name) }.orNull() }
    }

    private fun seat(slot: Face): Face? = when (slot.surface) {
        is Cone -> slot.takeIf { it.edges.size == 2 && it.edges.all(Edge::isClosed) && betweenSteps(slot) }
        is BSplineSurface -> neighbours(slot).singleOrNull { it.forward && it.surface is Cylinder }
            ?.takeIf { neighbours(slot).any { it.forward && it.surface is Torus } }
        else -> null
    }

    private fun betweenSteps(slot: Face): Boolean {
        val rim = neighbours(slot)
        return rim.any { it.surface is Plane } && rim.any { it.surface is Cylinder }
    }

    // The coaxial walls form one meridian. The cross holes trim that meridian after its short steps have closed.
    private fun turned(slot: Face, seat: Face, axis: DrillAxis, name: String): Body? {
        val core = reachable(seat) { neighbours(it).filter(axis::turned) }.toSet()
        val stations = DrillStations(body, axis, neighbours).ordered(core) ?: return null
        val shape = BoreSection(axis).turned(stations) ?: return null
        return CrossDrills(core, neighbours, axis).found(stations)?.let { bores ->
            val stock = axis.revolve(shape, name)
            result(slot, axis.drilled(stock, bores, name), axis.fit)
        }
    }

    private fun result(slot: Face, cut: Body, fit: Tolerance): Body? {
        if (cut.isEmpty || BodyCheck.findings(cut, fit).isNotEmpty()) return null
        val shells = body.shelledHeld.value
        val isolated = shells.count == 1 || body.facesMeeting(cut.bounds, fit.linear).all { shells.shellOf(it) == shells.shellOf(slot) }
        if (!isolated) return null
        val faces = cut.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        return carriedBody(body, emptyMap(), faces).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

private class DrillAxis(val frame: Frame, val wall: Double, val fit: Tolerance) {
    val along = frame.z

    fun level(point: Vec3) = (point - frame.origin) dot along

    private fun parallel(other: Frame) = (other.z cross along).length <= fit.angular

    fun aligned(other: Frame) = parallel(other) && frame.offAxis(other.origin) <= fit.linear

    fun turned(face: Face): Boolean = when (val surface = face.surface) {
        is Cylinder -> aligned(surface.frame)
        is Cone -> aligned(surface.frame)
        is Torus -> aligned(surface.frame)
        is Plane -> parallel(surface.frame)
        is Sphere -> frame.offAxis(surface.frame.origin) <= fit.linear
        else -> false
    }

    fun revolve(path: ProfileLoop.Path, name: String): Body {
        val section = Frame(frame.origin, (frame.x + frame.y).normalized(), along)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile(path), section, axis, TWO_PI, "$name.turn", fit).orFail()
    }

    fun drilled(stock: Body, drills: List<Cylinder>, name: String): Body {
        val size = stock.bounds.size.length
        val tools = drills.mapIndexed { i, drill ->
            val start = frame.origin + along * level(drill.frame.origin) - drill.frame.z * size
            val base = drill.frame.copy(origin = start)
            Solids.cylinder(drill.radius + wall, size + size, "$name.drill$i", base, fit).orFail()
        }
        return Booleans.subtract(stock, Body(tools.flatMap { it.faces }), fit).orFail()
    }
}

private class DrillStation(val face: Face, val start: Vec2, val end: Vec2)

private class DrillStations(private val body: Body, private val axis: DrillAxis, private val neighbours: (Face) -> Set<Face>) {
    private val fit = axis.fit

    fun ordered(core: Set<Face>): List<DrillStation>? {
        val links = core.associateWith { face -> neighbours(face).filter { it in core } }
        val tip = links.filterValues { it.size == 1 }.keys.firstOrNull { it.surface is Plane } ?: return null
        if (links.values.any { it.size > 2 }) return null
        val walk = generateSequence<Pair<Face?, Face>>(null to tip) { (before, current) ->
            links.getValue(current).singleOrNull { it !== before }?.let { current to it }
        }.take(core.size).map { it.second }.toList()
        return if (walk.size == core.size && walk.last() !== tip) stations(walk) else null
    }

    private fun stations(walk: List<Face>): List<DrillStation>? {
        val joins = walk.zipWithNext().map { (a, b) -> join(a, b) ?: return null }
        val first = Vec2(0.0, joins.first().y)
        val last = finish(walk.last(), joins.last()) ?: return null
        val points = listOf(first) + joins + last
        val result = walk.mapIndexed { i, face -> DrillStation(face, points[i], points[i + 1]) }
        val ordered = when {
            last.y > first.y + fit.linear -> result
            last.y < first.y - fit.linear && walk.last().surface is Plane ->
                result.asReversed().map { DrillStation(it.face, it.end, it.start) }
            else -> null
        }
        return ordered?.takeIf { it.all(::directed) }
    }

    private fun directed(step: DrillStation): Boolean {
        val face = step.face
        val way = step.end - step.start
        return when (val surface = face.surface) {
            is Plane -> way.x * (face.normalAt(surface.frame.origin) dot axis.along) < -fit.linear
            is Cylinder -> (way.y > 0) == face.forward && abs(way.y) > fit.linear
            is Torus -> quarter(step, surface)
            is Sphere -> {
                val centre = axis.level(surface.frame.origin)
                val equator = if (face.forward) step.end.y else step.start.y
                abs(equator - centre) <= fit.linear && (way.y > 0) == face.forward
            }
            is Cone -> true
            else -> false
        }
    }

    private fun quarter(step: DrillStation, surface: Torus): Boolean {
        val centre = Vec2(surface.major, axis.level(surface.frame.origin))
        val a = step.start - centre
        val b = step.end - centre
        val across = abs(a.y) <= fit.linear && abs(b.x) <= fit.linear
        val along = abs(a.x) <= fit.linear && abs(b.y) <= fit.linear
        return (across || along) && ((a cross b) > 0.0) == step.face.forward
    }

    private fun join(a: Face, b: Face): Vec2? {
        val rims = a.edges.filter { b in body.facesOn(it) }
        val at = rims.map { (it.curve as? Circle)?.takeIf { arc -> axis.aligned(arc.frame) } ?: return null }
        val point = at.firstOrNull()?.let { Vec2(it.radius, axis.level(it.frame.origin)) }
        return point?.takeIf { p -> at.all { arc -> p.distanceTo(Vec2(arc.radius, axis.level(arc.frame.origin))) <= fit.linear } }
    }

    private fun finish(face: Face, join: Vec2): Vec2? = when (val s = face.surface) {
        is Plane -> Vec2(0.0, join.y)
        is Sphere -> {
            val center = axis.level(s.frame.origin)
            val toward = face.edges.map { axis.level(it.midpoint) - center }.maxByOrNull { abs(it) } ?: 0.0
            Vec2(0.0, center + sign(toward) * s.radius).takeIf { abs(toward) > fit.linear && !face.forward }
        }
        else -> null
    }
}

private class CrossDrills(private val core: Set<Face>, private val neighbours: (Face) -> Set<Face>, private val axis: DrillAxis) {
    private val fit = axis.fit

    private class Mouth(val bore: Face, val seat: Face?)

    fun found(stations: List<DrillStation>): List<Cylinder>? {
        val rim = core.flatMap(neighbours).filterNot { it in core }.toSet()
        val holes = rim.map { channel(it) ?: return null }.toSet()
        val spans = DrillSpans(stations, axis)
        val mouths = holes.map { mouth(it, spans) ?: return null }
        return cylinders(mouths)
    }

    private fun cylinders(mouths: List<Mouth>): List<Cylinder>? {
        val plain = mouths.filter { it.seat == null }.map { it.bore.surface as Cylinder }
        val paired = mouths.filter { it.seat != null }.groupBy({ it.seat }, { it.bore })
        val drills = plain + paired.values.map { pair(it) ?: return null }
        return drills.sortedBy { axis.level(it.frame.origin) }.takeIf { it.isNotEmpty() && apart(it) }
    }

    private fun channel(face: Face): Face? = when (face.surface) {
        is Cylinder -> face
        is Torus, is BSplineSurface -> neighbours(face).singleOrNull { it !in core && it.surface is Cylinder }
        else -> null
    }

    private fun mouth(bore: Face, spans: DrillSpans): Mouth? {
        val hole = bore.surface as Cylinder
        if (bore.forward || !centered(hole)) return null
        val rim = neighbours(bore) - core
        return when {
            rim.isEmpty() -> through(bore, hole, spans)
            rim.any { face -> neighbours(face).any { it !== bore && it !in rim && it !in core } } -> null
            spans.meeting(hole) != rim.size -> null
            else -> rings(bore, rim)?.let { Mouth(bore, it) }
        }
    }

    private fun through(bore: Face, hole: Cylinder, spans: DrillSpans): Mouth? {
        val on = neighbours(bore).singleOrNull() ?: return null
        val shaft = on.surface as? Cylinder ?: return null
        val room = shaft.radius - axis.wall > hole.radius + axis.wall + fit.linear
        val pierced = bore.edges.size == 2 && bore.edges.all { it.isClosed }
        val through = on.forward && room && pierced
        return if (through && spans.meeting(hole) == 1) Mouth(bore, null) else null
    }

    private fun centered(hole: Cylinder): Boolean {
        val arm = hole.frame.origin - axis.frame.origin
        val across = axis.along cross hole.frame.z
        return abs(hole.frame.z dot axis.along) <= fit.angular && abs(arm dot across) <= fit.linear
    }

    private fun pair(faces: List<Face>): Cylinder? {
        val hole = faces.first().surface as Cylinder
        val other = faces.last()
        val on = other.edges.first().midpoint
        val way = { face: Face -> (face.edges.first().midpoint - axis.frame.origin) dot hole.frame.z }
        return hole.takeIf {
            faces.size == 2 && hole.coincidesWith(other.surface, fit, on) && way(faces.first()) * way(other) < 0.0
        }
    }

    private fun apart(drills: List<Cylinder>): Boolean = drills.zipWithNext().all { (a, b) ->
        axis.level(b.frame.origin) - axis.level(a.frame.origin) > a.radius + b.radius + 2 * axis.wall + fit.linear
    }

    private fun rings(bore: Face, patch: Set<Face>): Face? {
        val rolls = neighbours(bore).filter { it.surface is Torus && it.forward }
        val sides = neighbours(bore).filter { it.surface is BSplineSurface }
        if (rolls.size != 2 || sides.size != rolls.size || patch != (rolls + sides).toSet()) return null
        val seats = rolls.map { support(it, bore, sides) ?: return null }
        return seats.singleOrNull { it.forward }?.takeIf { seats.any { sphere -> !sphere.forward } }
    }

    private fun support(face: Face, bore: Face, sides: List<Face>): Face? {
        val sphere = neighbours(face).singleOrNull { it.surface is Sphere && it in core } ?: return null
        val spline = neighbours(face).singleOrNull { it in sides } ?: return null
        val shaft = neighbours(spline).singleOrNull { it.surface is Cylinder && it in core }
        val ring = face.surface as Torus
        return sphere.takeIf {
            shaft != null && adjacent(bore, sphere, shaft, ring) && folds(ring, bore.surface as Cylinder, spline)
        }
    }

    private fun adjacent(bore: Face, sphere: Face, shaft: Face, ring: Torus): Boolean {
        val support = sphere.surface as Sphere
        val center = support.frame.origin
        val hole = bore.surface as Cylinder
        val level = abs(axis.level(hole.frame.origin) - axis.level(center)) <= fit.linear
        val tube = abs((shaft.surface as Cylinder).radius - support.radius) <= fit.linear && shaft.forward == sphere.forward
        val stand = (ring.frame.origin - center).length
        val rolling = Vec2(stand, ring.major).length
        val contact = if (sphere.forward) support.radius - ring.minor else support.radius + ring.minor
        return level && tube && abs(rolling - contact) <= fit.linear
    }

    private fun folds(ring: Torus, hole: Cylinder, spline: Face): Boolean {
        val joins = abs(hole.radius + ring.minor - ring.major) <= fit.linear && hole.frame.offAxis(ring.frame.origin) <= fit.linear
        val aligned = (hole.frame.z cross ring.frame.z).length <= fit.angular
        val skin = spline.surface as BSplineSurface
        val matching = aligned && joins && ring.minor < axis.wall
        return matching && skin.foldsOffset(if (spline.forward) -axis.wall else axis.wall)
    }
}

// The levels along each step are monotone. Subtracting the ends before a drill counts the walls it can cut.
private class DrillSpans(stations: List<DrillStation>, private val axis: DrillAxis) {
    private val starts = stations.map { minOf(it.start.y, it.end.y) }.sorted()
    private val ends = stations.map { maxOf(it.start.y, it.end.y) }.sorted()

    fun meeting(hole: Cylinder): Int {
        val at = axis.level(hole.frame.origin)
        val reach = hole.radius + axis.wall + axis.fit.linear
        return starts.before(at + reach) - ends.before(at - reach)
    }

    private fun List<Double>.before(level: Double) = binarySearch { if (it < level) -1 else 1 }.inv()
}

private class BoreSection(private val axis: DrillAxis) {
    private val fit = axis.fit
    private val wall = axis.wall

    private class Side(val station: DrillStation, val trace: Traced) {
        fun segment(end: Vec2) = when (trace) {
            is Traced.Line -> Segment.LineTo(end)
            is Traced.Round -> Segment.ArcTo(end, trace.centre, station.face.forward)
        }
    }

    private fun side(station: DrillStation): Side? {
        val face = station.face
        val shift = if (face.forward) -wall else wall
        val moved = when (val surface = face.surface) {
            is Plane -> {
                val at = axis.level(surface.frame.origin) - wall * (face.normalAt(surface.frame.origin) dot axis.along)
                Traced.Line(Vec2(0.0, at), Vec2(1.0, 0.0))
            }
            is Cylinder -> Traced.Line(Vec2(surface.radius + shift, 0.0), Vec2(0.0, 1.0)).takeIf { it.point.x > fit.linear }
            is Sphere -> Traced.Round(Vec2(0.0, axis.level(surface.frame.origin)), surface.radius + shift)
            is Torus -> Traced.Round(Vec2(surface.major, axis.level(surface.frame.origin)), surface.minor + shift)
            else -> null
        }
        return moved?.takeUnless { it is Traced.Round && it.radius <= fit.linear }?.let { Side(station, it) }
    }

    private fun lineArc(line: Traced.Line, side: Side): Vec2? {
        val arc = side.trace as Traced.Round
        val foot = line.nearest(arc.centre)
        val delta = foot.distanceTo(arc.centre)
        val points = if (abs(delta - arc.radius) <= fit.linear) listOf(foot) else crossings(line, arc)
        return points.singleOrNull { inSector(side.station, it - arc.centre) }
    }

    // Moving past a groove can remove its shoulder. Only one root still lies on the quarter that bordered it.
    private fun inSector(step: DrillStation, arm: Vec2): Boolean = when (val surface = step.face.surface) {
        is Torus -> {
            val centre = Vec2(surface.major, axis.level(surface.frame.origin))
            val slack = -fit.linear * surface.minor
            (arm dot (step.start - centre)) >= slack && (arm dot (step.end - centre)) >= slack
        }
        is Sphere -> arm.y <= fit.linear
        else -> false
    }

    private fun join(a: Side, b: Side): Vec2? {
        val x = a.trace
        val y = b.trace
        return when {
            x is Traced.Line && y is Traced.Round -> lineArc(x, b)
            y is Traced.Line && x is Traced.Round -> lineArc(y, a)
            else -> crossings(x, y).singleOrNull()
        }
    }

    private fun gone(stations: List<DrillStation>, i: Int): Boolean {
        val previous = stations.getOrNull(i - 1)?.let(::side) ?: return false
        val next = stations.getOrNull(i + 1)?.let(::side) ?: return false
        val a = previous.station
        val b = next.station
        val convex = ((a.end - a.start) cross (b.end - b.start)) > 0.0
        val pair = listOf(a.face.surface, b.face.surface)
        val face = stations[i].face
        val corner = pair.any { it is Plane } && pair.any { it is Cylinder }
        return convex && corner && disappears(face, previous, next)
    }

    private fun disappears(face: Face, previous: Side, next: Side): Boolean = when (val surface = face.surface) {
        is Cone -> join(previous, next)?.let {
            val point = axis.frame.origin + axis.frame.x * it.x + axis.along * it.y
            val distance = surface.signedDistance(point) * if (face.forward) 1.0 else -1.0
            distance < -wall + fit.linear
        } == true
        is Torus -> face.forward && surface.minor <= wall
        else -> false
    }

    fun turned(stations: List<DrillStation>): ProfileLoop.Path? {
        val kept = stations.filterIndexed { i, _ -> !gone(stations, i) }
        val sides = kept.map { side(it) ?: return null }
        val start = Vec2(0.0, (sides.first().trace as? Traced.Line)?.point?.y ?: return null)
        val closed = sides.last().trace
        val finish = when (closed) {
            is Traced.Line -> Vec2(0.0, closed.point.y)
            is Traced.Round -> Vec2(0.0, closed.centre.y - closed.radius)
        }
        val piece = Chain(start)
        return if (sides.all(piece::add)) piece.closed(finish) else null
    }

    // Each displaced side enters the chain once. A groove round removes the neighbouring sides it overtakes.
    private inner class Chain(private val start: Vec2) {
        private val stops = mutableListOf(start)
        private val used = mutableListOf<Side>()

        fun add(next: Side): Boolean {
            while (used.isNotEmpty()) {
                val before = used.last()
                val end = join(before, next) ?: return false
                val way = before.station.end - before.station.start
                if (((end - stops.last()) dot way) > fit.linear * way.length) {
                    stops.add(end)
                    break
                }
                if (!overtaken(next)) return false
                stops.removeAt(stops.lastIndex)
                used.removeAt(used.lastIndex)
            }
            used.add(next)
            return true
        }

        private fun overtaken(next: Side): Boolean {
            if (used.size < 2 || used.last().trace !is Traced.Line) return false
            val earlier = used[used.lastIndex - 1].station.face
            val later = next.station.face
            return (earlier.surface is Torus && !earlier.forward) || (later.surface is Torus && !later.forward)
        }

        fun closed(finish: Vec2): ProfileLoop.Path? {
            val last = used.last().station
            val way = last.end - last.start
            if (((finish - stops.last()) dot way) <= fit.linear * way.length) return null
            val ends = stops.drop(1) + finish
            val path = used.zip(ends) { s, to -> s.segment(to) } + Segment.LineTo(start)
            return ProfileLoop.Path(start, path)
        }
    }
}
