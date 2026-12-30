package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

// When both shifted flanks meet below their land, the flanks alone bound the hollow all the way round.
internal fun hollowUnderGrooves(
    body: Body,
    opening: FaceName?,
    wall: Double,
    name: String,
    asked: Tolerance,
    neighbours: (Face) -> Set<Face> = body::facesBeside,
): Body? {
    val opened = opening?.let { body.facesCalled(it).singleOrNull() } ?: return null
    val land = when {
        opened.surface is Cylinder && opened.forward -> opened
        opened.surface is Torus && opened.forward -> neighbours(opened).firstOrNull { it.forward && it.surface is Cylinder }
        opened.surface is Cone && opened.forward -> neighbours(opened).singleOrNull { it.forward && it.surface is Cylinder }
            ?: landBehindBevel(body, opened, wall, neighbours)
        opened.surface is Cone -> landBehindBevel(body, opened, wall, neighbours)
        else -> null
    } ?: return null
    val tolerance = asked.over(body)
    val wheel = GroovedWheel(body, land.surface as Cylinder, wall, tolerance, neighbours)
    val built = outcomeOf { wheel.hollow(land, opened, name) }.orNull() ?: return null
    return built.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}

private fun landBehindBevel(body: Body, face: Face, wall: Double, neighbours: (Face) -> Set<Face>): Face? {
    if (face.edges.size != 2 || face.edges.any { !it.isClosed || it.curve !is Circle }) return null
    val bevel = face.surface as? Cone ?: return null
    val level = face.edges.map { (it.midpoint - bevel.frame.origin) dot bevel.frame.z }
    if (abs(level.first() - level.last()) > 2 * wall) return null
    return bevelPlane(face, neighbours)?.let { outerLand(body, it, neighbours) }
}

private fun bevelPlane(bevel: Face, neighbours: (Face) -> Set<Face>): Face? {
    val support = neighbours(bevel)
    val tube = support.singleOrNull { it.surface is Cylinder } ?: return null
    val faces = if (tube.forward) {
        val fillet = neighbours(tube).singleOrNull { it.surface is Torus && !it.forward } ?: return null
        neighbours(fillet)
    } else {
        support
    }
    return faces.singleOrNull { it.surface is Plane }
}

private fun outerLand(body: Body, plane: Face, neighbours: (Face) -> Set<Face>): Face? {
    val outer = plane.edges.maxByOrNull { (it.curve as? Circle)?.radius ?: 0.0 } ?: return null
    val cap = body.facesOn(outer).singleOrNull { it.surface is Cone } ?: return null
    val round = neighbours(cap).firstOrNull { it.surface is Torus && it.forward } ?: return null
    return neighbours(round).firstOrNull { it.forward && it.surface is Cylinder }
}

// A flange no thicker than two walls leaves room for a hollow only in the hub.
internal fun hollowUnderFlange(
    body: Body,
    opening: FaceName?,
    wall: Double,
    name: String,
    asked: Tolerance,
    neighbours: (Face) -> Set<Face> = body::facesBeside,
): Body? {
    val opened = opening?.let { body.facesCalled(it).singleOrNull() } ?: return null
    if (opened.surface !is Cylinder && opened.surface !is Cone && opened.surface !is Plane) return null
    val tolerance = asked.over(body)
    val hollow = outcomeOf { ThinFlange(body, wall, tolerance, neighbours).hub(opened, name) }.orNull() ?: return null
    val inside = hollow.faces.map { face ->
        Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)
    }
    val made = carriedBody(body, emptyMap(), inside)
    return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}

private class FlangeEnd(val bevel: Face, val plane: Face, val outer: Circle, val inner: Circle)

private class ThinFlange(
    private val body: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face>,
) {
    private val error = fit.linear

    private fun annular(face: Face) = face.edges.size == 2 && face.edges.all { it.isClosed && it.curve is Circle }

    private fun outer(face: Face) = face.surface is Cone && face.forward

    private fun ring(face: Face) = face.surface is Cylinder && face.forward

    private fun land(face: Face): Face? {
        if (ring(face)) return face
        if (face.surface is Cylinder && !annular(face)) return neighbours(face).firstOrNull(::ring)
        if (outer(face)) return neighbours(face).firstOrNull(::ring)
        if (!annular(face)) return null
        val pending = ArrayDeque<Face>()
        val seen = mutableSetOf(face)
        pending.add(face)
        while (pending.isNotEmpty()) {
            val next = neighbours(pending.removeFirst()).filter { seen.add(it) }
            val bevel = next.firstOrNull(::outer)
            if (bevel != null) return neighbours(bevel).firstOrNull(::ring)
            next.filterTo(pending, ::annular)
        }
        return null
    }

    private fun end(bevel: Face): FlangeEnd? {
        val plane = neighbours(bevel).singleOrNull { it.surface is Plane } ?: return null
        if (!annular(plane)) return null
        val (inner, outer) = plane.edges.sortedBy { (it.curve as Circle).radius }
        return FlangeEnd(bevel, plane, outer.curve as Circle, inner.curve as Circle).takeIf { bevel in body.facesOn(outer) }
    }

    private fun axis(base: FlangeEnd, shoulder: FlangeEnd): Frame? {
        val origin = base.outer.frame.origin
        val x = base.outer.frame.x
        val up = -base.plane.normalAt(origin)
        val above = shoulder.outer.frame.origin
        if ((shoulder.plane.normalAt(above) - up).length > fit.angular) return null
        val gap = (above - origin) dot up
        return Frame(origin, x, up cross x).takeIf { gap > error && gap <= 2 * wall + error && it.offAxis(above) <= error }
    }

    private fun onAxis(frame: Frame, axis: Frame) = (frame.z cross axis.z).length <= fit.angular && axis.offAxis(frame.origin) <= error

    private fun outside(end: FlangeEnd, frame: Frame, radius: Double): Boolean {
        val bevel = end.bevel.surface as Cone
        return end.outer.radius > radius + wall + error && onAxis(bevel.frame, frame) && onAxis(end.inner.frame, frame)
    }

    private fun far(face: Face, axis: Frame, radius: Double): Boolean {
        val tube = face.surface as? Cylinder ?: return false
        if ((tube.frame.z cross axis.z).length > fit.angular) return false
        val r = if (face.forward) tube.radius else axis.offAxis(tube.frame.origin) - tube.radius
        return r > radius + wall + error && (!face.forward || onAxis(tube.frame, axis))
    }

    private fun rim(base: FlangeEnd, shoulder: FlangeEnd, frame: Frame): Set<Face>? {
        val radius = shoulder.inner.radius
        if (!outside(base, frame, radius) || !outside(shoulder, frame, radius)) return null
        val side = neighbours(base.bevel) - base.plane
        if (side != neighbours(shoulder.bevel) - shoulder.plane) return null
        val ends = setOf(base.bevel, shoulder.bevel)
        val all = side + ends
        val isolated = side.all { wall ->
            val adjacent = neighbours(wall)
            far(wall, frame, radius) && adjacent.containsAll(ends) && all.containsAll(adjacent)
        }
        return all.takeIf { isolated }
    }

    private fun section(base: FlangeEnd, shoulder: FlangeEnd): List<Face>? {
        val path = mutableListOf(base.plane)
        val seen = mutableSetOf(base.plane)
        var previous = base.bevel
        while (path.last() !== shoulder.plane) {
            val current = path.last()
            val next = neighbours(current).singleOrNull { it !== previous } ?: return null
            if (!annular(next) || !seen.add(next)) return null
            previous = current
            path += next
        }
        return path
    }

    fun hub(opened: Face, name: String): Body? {
        val picked = land(opened) ?: return null
        val ends = neighbours(picked).filter(::outer).mapNotNull(::end).takeIf { it.size == 2 } ?: return null
        return hollow(ends.sortedBy { it.inner.radius }, opened, name)
    }

    private fun hollow(ends: List<FlangeEnd>, opened: Face, name: String): Body? {
        val axis = axis(ends.first(), ends.last()) ?: return null
        return hollow(ends.first(), ends.last(), axis, opened, name)
    }

    private fun hollow(base: FlangeEnd, shoulder: FlangeEnd, axis: Frame, opened: Face, name: String): Body? {
        val rim = rim(base, shoulder, axis) ?: return null
        val profile = section(base, shoulder) ?: return null
        if (profile.size + rim.size != body.faces.size) return null
        val depth = (shoulder.outer.frame.origin - axis.origin) dot axis.z
        if (depth < 2 * wall - error && opened !in rim) return null
        val bevel = opened.takeUnless { it in rim || it === shoulder.plane }
        if (bevel != null && (bevel.forward || bevel.surface !is Cone)) return null
        return HubSection(axis, wall, fit).closed(profile, shoulder.inner.radius, bevel, name)
    }
}

private data class SideLine(val n: Vec2, val h: Double) {
    fun crossing(b: SideLine, angle: Double): Vec2? {
        val det = n cross b.n
        return if (abs(det) <= angle) null else (Vec2(b.n.y, -b.n.x) * h - Vec2(n.y, -n.x) * b.h) * (1.0 / det)
    }

    fun height(r: Double) = (h - n.x * r) / n.y
}

private class Flank(val face: Face, val line: SideLine)
private class Ends(val lower: Face, val upper: Face)
private class Bore(val face: Face, val centre: Vec2, val radius: Double)
private class Hub(val section: List<Face>, val holes: List<Bore>, val solidCentre: Boolean = false)

private class GroovedWheel(
    private val body: Body,
    private val rim: Cylinder,
    private val wall: Double,
    private val tolerance: Tolerance,
    private val neighbours: (Face) -> Set<Face>,
) {
    private val axis = rim.frame
    private val error = tolerance.linear
    private val angle = tolerance.angular
    private val caps = mutableMapOf<Face, Face>()
    private val recessed = mutableSetOf<Face>()
    private val used = mutableSetOf<Face>()

    private fun parallel(frame: Frame) = (axis.z cross frame.z).length <= angle

    private fun aligned(frame: Frame) = parallel(frame) && axis.offAxis(frame.origin) <= error

    private fun axial(face: Face) = (face.surface as? Plane)?.let { parallel(it.frame) } == true

    private fun flat(p: Vec3) = Vec2(p dot axis.x, p dot axis.y)

    private fun height(p: Vec3) = (p - axis.origin) dot axis.z

    private fun coaxial(e: Edge) = (e.curve as? Circle)?.let { e.isClosed && aligned(it.frame) } == true

    private fun beside(face: Face, e: Edge) = body.facesOn(e).singleOrNull { it !== face }

    fun hollow(start: Face, opened: Face, name: String): Body? {
        val sides = walk(start) ?: return null
        if (opened !in used && opened.surface !is Cone) return null
        val border = polygon(sides) ?: return null
        val outer = border.maxOf { it.length }
        if (caps.keys.any { !behindRound(it, outer) }) return null
        val endings = caps.values.toSet().takeIf { it.size == 2 } ?: return null
        val ordered = endings.sortedBy { it.normalAt(it.edges.first().midpoint) dot axis.z }
        val support = Ends(ordered.first(), ordered.last())
        return when {
            endings.all(::axial) && opened in used -> flatEnds(support, border, name)
            endings.all { it.surface is Cone } -> conicalEnds(support, sides, border, opened, name)
            else -> null
        }
    }

    private fun conicalEnds(support: Ends, sides: List<Flank>, border: List<Vec2>, opened: Face, name: String): Body? {
        val hub = hub(support, border.minOf { it.length }) ?: return null
        if (used.size != body.faces.size) return null
        val hidden = opened.takeIf { it.surface is Cone && it !in recessed }
        val cut = HubSection(axis, wall, tolerance).turn(hub, border.minOf { it.length }, hidden, name) ?: return null
        return PolygonEnds(axis, name, tolerance).fit(body, cut, sides, border)
    }

    // A bevel that has pulled beyond the shifted flanks leaves a flat shoulder.
    private fun plain(cap: Face, limit: Double): Boolean {
        val bevel = cap.surface as? Cone ?: return false
        val plane = caps.getValue(cap)
        val p = (plane.surface as Plane).frame.origin
        val distance = (p - plane.normalAt(p) * wall - bevel.frame.origin) dot bevel.frame.z
        val stop = bevel.radius + bevel.slope * distance - wall * sqrt(1.0 + bevel.slope * bevel.slope)
        return stop > limit + error
    }

    private fun centralSection(ends: Ends): Hub? {
        val section = mutableListOf(ends.lower)
        var face = ends.lower
        while (face !== ends.upper) {
            face = nextRing(face, ends.upper) ?: return null
            if (face !== ends.upper && !used.add(face)) return null
            val torus = face.surface as? Torus
            val collapsed = torus != null && face.forward && torus.minor <= wall + error && aligned(torus.frame)
            if (!collapsed) section += face
        }
        return Hub(section, emptyList()).takeIf { used.size == body.faces.size }
    }

    private fun nextRing(face: Face, end: Face) = face.edges.filter(::coaxial).mapNotNull { beside(face, it) }
        .singleOrNull { it !in used || it === end }

    private fun flatAt(radius: Double) = caps.keys.all { plain(it, radius) }

    private fun flatEnds(ends: Ends, border: List<Vec2>, name: String): Body? {
        if (!flatAt(border.maxOf { it.length })) return null
        val profile = centralSection(ends) ?: return null
        val stock = HubSection(axis, wall, tolerance).turn(profile, rim.radius, null, name) ?: return null
        val low = stock.bounds.corners.minBy(::height)
        val high = stock.bounds.corners.maxBy(::height)
        val start = height(low) - wall
        val frame = axis.copy(origin = axis.origin + axis.z * start)
        val cutter = Solids.extrude(Profile.polygon(border), frame, height(high) + wall - start, "$name.sides", tolerance).orFail()
        val hollow = Booleans.intersect(stock, cutter, tolerance).orFail()
        val cavity = hollow.faces.map { face ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)
        }
        return carriedBody(body, emptyMap(), cavity)
    }

    private fun walk(start: Face): List<Flank>? {
        val flanks = mutableListOf<Flank>()
        var land = start
        var came: Face? = null
        do {
            val pair = nextFlanks(land, came) ?: return null
            flanks += pair
            came = pair.last().face
            land = neighbours(came).singleOrNull { it.surface is Cylinder } ?: return null
        } while (land !== start)
        val a = flanks.first().line.n
        val b = flanks[1].line.n
        return if ((a cross b) < 0.0) flanks else flanks.asReversed()
    }

    private fun nextFlanks(land: Face, previous: Face?): List<Flank>? {
        val planes = sidePlanes(land) ?: return null
        val left = planes.firstOrNull { it !== previous } ?: return null
        val right = neighbours(left).singleOrNull { it.surface is Plane } ?: return null
        return listOf(left, right).map { flank(it) ?: return null }
    }

    private fun sidePlanes(land: Face): List<Face>? {
        val cylinder = land.surface as? Cylinder ?: return null
        if (!land.forward || !aligned(cylinder.frame) || abs(cylinder.radius - rim.radius) > error) return null
        val (rounds, planes) = neighbours(land).partition { it.surface is Torus || it.surface is Cone }
        if (rounds.size != 2 || planes.size != 2 || land.edges.size != rounds.size + planes.size) return null
        return planes.takeIf { used.add(land) && endsOf(rounds) }
    }

    private fun endsOf(rounds: List<Face>): Boolean {
        return rounds.all { round ->
            val end = caps[round] ?: cap(round)?.also { caps[round] = it } ?: return@all false
            used.add(round)
            used.add(end)
            true
        }
    }

    private fun cap(round: Face): Face? {
        val bevel = round.surface as? Cone
        if (bevel != null) {
            if (!round.forward || !aligned(bevel.frame)) return null
            return neighbours(round).singleOrNull(::axial)
        }
        return roundedCap(round)
    }

    // The entire offset arc lies within one residual radius of its major circle.
    private fun behindRound(round: Face, outer: Double): Boolean {
        val torus = round.surface as? Torus ?: return true
        val residual = abs(torus.minor - wall)
        if (residual <= error) return true
        val cap = caps.getValue(round)
        val centre = torus.frame.origin + torus.frame.x * torus.major
        val distance = cap.surface.signedDistance(centre) * if (cap.forward) 1.0 else -1.0
        return abs(distance + torus.minor) <= error && outer + residual + error < torus.major
    }

    private fun roundedCap(round: Face): Face? {
        val torus = round.surface as? Torus ?: return null
        if (!round.forward || !aligned(torus.frame)) return null
        if (abs(torus.major + torus.minor - rim.radius) > error) return null
        val cap = neighbours(round).singleOrNull { it.surface is Cone } ?: return null
        val cone = cap.surface as Cone
        return cap.takeIf { aligned(cone.frame) && abs(cone.slope) > angle }
    }

    private fun flank(face: Face): Flank? {
        val plane = face.surface as? Plane ?: return null
        if (!used.add(face) || face.loops.size != 1) return null
        val n = face.normalAt(plane.frame.origin)
        val h = (n dot (plane.frame.origin - axis.origin)) - wall
        return Flank(face, SideLine(flat(n), h)).takeIf { h > error && abs(n dot axis.z) <= angle }
    }

    private fun polygon(sides: List<Flank>): List<Vec2>? {
        val vertices = sides.indices.map { i ->
            val before = sides[if (i == 0) sides.lastIndex else i - 1].line
            before.crossing(sides[i].line, angle) ?: return null
        }
        val step = sides.indices.map { i ->
            val a = vertices[i]
            val b = vertices[(i + 1) % sides.size]
            val t = a cross b
            if (t <= 0.0 || a.length >= rim.radius - wall - error) return null
            atan2(t, a dot b)
        }
        return vertices.takeIf { abs(step.sum() - TWO_PI) <= angle * sides.size }
    }

    private fun end(cone: Face) = cone.edges.filter(::coaxial).mapNotNull { beside(cone, it) }.singleOrNull(::axial)

    private fun hub(support: Ends, radius: Double): Hub? {
        val lo = end(support.lower) ?: return null
        val hi = end(support.upper) ?: return null
        val holes = lo.edges.filterNot(::coaxial).map { edge -> bore(lo, edge, hi, radius) ?: return null }
        if (lo.edges.count(::coaxial) == 1 && hi.edges.count(::coaxial) == 1) {
            used.add(lo)
            used.add(hi)
            return Hub(listOf(support.lower, lo, hi, support.upper), holes, solidCentre = true)
        }
        return section(lo, hi, support)?.let { Hub(it, holes) }
    }

    private fun section(lo: Face, hi: Face, support: Ends): List<Face>? {
        val section = mutableListOf(support.lower)
        var face = lo
        while (face !== hi) {
            if (!used.add(face)) return null
            val next = following(face, section.last(), hi) ?: return null
            section += face
            face = next
        }
        used.add(hi)
        return section + hi + support.upper
    }

    private fun following(face: Face, previous: Face, end: Face): Face? {
        val edge = face.edges.singleOrNull { coaxial(it) && beside(face, it) !== previous } ?: return null
        return beside(face, edge)?.takeIf { it === end || it.edges.size == 2 }
    }

    private fun bore(lo: Face, first: Edge, hi: Face, limit: Double): Bore? {
        val lower = beside(lo, first) ?: return null
        val tube = across(lower, lo) ?: return null
        val upper = across(tube, lower) ?: return null
        if (across(upper, tube) !== hi) return null
        val cylinder = tube.surface as? Cylinder ?: return null
        if (tube.forward || !parallel(cylinder.frame)) return null
        val hole = Bore(tube, flat(cylinder.frame.origin - axis.origin), cylinder.radius + wall)
        val clear = bevel(lower, lo, hole) && bevel(upper, hi, hole) && hole.centre.length + hole.radius < limit - error
        recessed.add(lower)
        recessed.add(upper)
        return hole.takeIf { clear && used.addAll(listOf(lower, tube, upper)) }
    }

    private fun across(face: Face, prev: Face) = neighbours(face).singleOrNull { it !== prev }?.takeIf {
        face.edges.size == 2 && face.edges.all { e -> e.isClosed && e.curve is Circle }
    }

    private fun bevel(face: Face, end: Face, hole: Bore): Boolean {
        val cone = face.surface as? Cone ?: return false
        val plane = end.surface as Plane
        val delta = (plane.frame.origin - end.normalAt(plane.frame.origin) * wall - cone.frame.origin) dot cone.frame.z
        val r = cone.radius + cone.slope * delta + wall * sqrt(1.0 + cone.slope * cone.slope)
        val same = flat(cone.frame.origin - axis.origin).distanceTo(hole.centre) <= error
        return same && !face.forward && parallel(cone.frame) && r <= hole.radius + error
    }
}

private class Meridian(val line: SideLine?, val centre: Vec2? = null, val radius: Double = 0.0) {
    fun join(next: Meridian, fit: Tolerance): Vec2? = when {
        line != null && next.line != null -> line.crossing(next.line, fit.angular)
        centre != null && next.line != null -> touch(next.line, fit.linear)
        next.centre != null && line != null -> next.touch(line, fit.linear)
        else -> null
    }

    fun under(flat: SideLine, end: Vec2): Vec2? {
        val c = centre ?: return null
        if (radius <= 0.0 || flat.n.y != -1.0 || flat.n.x != 0.0) return null
        val y = flat.height(c.x)
        if (y !in minOf(c.y, end.y)..maxOf(c.y, end.y)) return null
        val height = abs(c.y - y)
        if (height >= radius) return null
        return Vec2(c.x - sqrt((radius - height) * (radius + height)), y)
    }

    private fun touch(other: SideLine, error: Double): Vec2? {
        val c = centre ?: return null
        val h = other.h - (c dot other.n)
        return (c + other.n * h).takeIf { abs(h + radius) <= error }
    }
}

private class HubSection(private val axis: Frame, private val wall: Double, private val fit: Tolerance) {
    private fun level(frame: Frame) = (frame.origin - axis.origin) dot axis.z

    private fun aligned(frame: Frame) = axis.offAxis(frame.origin) <= fit.linear && (axis.z cross frame.z).length <= fit.angular

    // A straight STEP trim can stray from its cone. The section follows the support itself.
    private fun line(frame: Frame, normal: Vec2, radius: Double): Meridian {
        val h = normal.x * radius + normal.y * level(frame)
        return Meridian(SideLine(normal, h - wall))
    }

    private fun piece(face: Face): Meridian? {
        val out = if (face.forward) 1.0 else -1.0
        return when (val surface = face.surface) {
            is Plane -> {
                val n = face.normalAt(surface.frame.origin)
                line(surface.frame, Vec2(0.0, n dot axis.z), 0.0).takeIf { (n cross axis.z).length <= fit.angular }
            }
            is Cylinder -> line(surface.frame, Vec2(out, 0.0), surface.radius).takeIf { aligned(surface.frame) }
            is Cone -> {
                val n = Vec2(1.0, -surface.slope * (surface.frame.z dot axis.z))
                line(surface.frame, n * (out / n.length), surface.radius).takeIf { aligned(surface.frame) }
            }
            is Torus -> {
                val centre = Vec2(surface.major, level(surface.frame))
                val reach = wall - out * surface.minor
                Meridian(null, centre, reach).takeIf { (!face.forward || reach < -fit.linear) && aligned(surface.frame) }
            }
            else -> null
        }
    }

    private fun joints(run: List<Meridian>, edge: Double, trimmed: Map<Meridian, Meridian>): List<Vec2>? {
        val low = run.first().line?.height(edge) ?: return null
        val high = run.last().line?.height(edge) ?: return null
        val joins = (0 until run.lastIndex).map { i ->
            run[i].join(run[i + 1], fit) ?: acrossShoulder(run, i, trimmed) ?: return null
        }
        if (high - low <= fit.linear || joins.any { it.x < -fit.linear || it.x >= edge - fit.linear }) return null
        return listOf(Vec2(edge, low)) + joins + Vec2(edge, high)
    }

    // When the neck vanishes its end plane trims the inside of the shoulder round.
    private fun acrossShoulder(run: List<Meridian>, index: Int, trimmed: Map<Meridian, Meridian>): Vec2? {
        val round = run[index]
        val shoulder = run.getOrNull(index - 1) ?: return null
        val flat = run[index + 1].line ?: return null
        return when {
            trimmed[round] !== run[index + 1] || shoulder.line?.n != flat.n -> null
            else -> round.join(shoulder, fit)?.let { round.under(flat, it) }
        }
    }

    private fun vanished(section: List<Meridian>, points: List<Vec2>) = section.indices.filter { i ->
        val line = section[i].line ?: return@filter false
        val step = points[i + 1] - points[i]
        val tangent = Vec2(line.n.y, -line.n.x)
        (step dot tangent) < -fit.linear
    }

    private fun path(
        meridians: List<Meridian>,
        buried: Meridian?,
        jointsOf: (List<Meridian>, Map<Meridian, Meridian>) -> List<Vec2>?,
    ): ProfileLoop.Path? {
        val run = meridians.toMutableList()
        val trimmed = mutableMapOf<Meridian, Meridian>()
        while (true) {
            val points = jointsOf(run, trimmed) ?: return null
            val gone = vanished(run, points)
            if (gone.isEmpty()) return if (buried != null && buried in run) null else draw(run, points)
            if (gone.any { it == 0 || it == run.lastIndex }) return null
            gone.forEach { i ->
                if (run[i].line?.n == Vec2(1.0, 0.0) && run[i - 1].centre != null) trimmed[run[i - 1]] = run[i + 1]
            }
            gone.asReversed().forEach { run.removeAt(it) }
        }
    }

    private fun turnedIn(rim: Face) = rim.surface is Torus && !rim.forward

    fun closed(section: List<Face>, limit: Double, opened: Face?, name: String): Body? {
        if (!turnedIn(section[section.lastIndex - 1])) return null
        val run = section.map { piece(it) ?: return null }
        val picked = opened?.let { run.getOrNull(section.indexOf(it)) }
        val profile = path(run.dropLast(1), picked) { active, _ -> seamPoints(active, run.last(), limit) } ?: return null
        if (profile.start.x > limit + fit.linear || profile.segments.any { it.end.x > limit + fit.linear }) return null
        return revolved(profile, name)
    }

    private fun revolved(profile: ProfileLoop.Path, name: String): Body {
        val plane = Frame(axis.origin, axis.x, axis.z)
        val centre = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile(profile), plane, centre, TWO_PI, name, fit).orFail()
    }

    private fun seamPoints(run: List<Meridian>, last: Meridian, limit: Double): List<Vec2>? {
        val joins = (run + last).zipWithNext().map { (a, b) -> a.join(b, fit) ?: return null }
        val base = run.first().line ?: return null
        val end = joins.last()
        return when {
            abs(end.x - limit) > fit.linear -> null
            abs(base.height(end.x) - end.y) <= fit.linear -> listOf(end) + joins
            else -> clippedSeam(run.last(), base, joins)
        }
    }

    private fun clippedSeam(round: Meridian, base: SideLine, joins: List<Vec2>): List<Vec2>? {
        val c = round.centre ?: return null
        val prior = joins.getOrNull(joins.lastIndex - 1) ?: return null
        val end = joins.last()
        return when {
            end.y >= c.y || abs(end.x - c.x) > fit.linear -> null
            prior.distanceTo(Vec2(c.x - round.radius, c.y)) > fit.linear -> null
            else -> round.under(base, end)?.let { listOf(it) + joins.dropLast(1) + it }
        }
    }

    private fun draw(run: List<Meridian>, points: List<Vec2>): ProfileLoop.Path {
        val sides = run.indices.mapNotNull { i ->
            val to = points[i + 1]
            val centre = run[i].centre
            when {
                points[i].distanceTo(to) <= fit.linear -> null
                centre == null -> Segment.LineTo(to)
                else -> Segment.ArcTo(to, centre, ((points[i] - centre) cross (to - centre)) > 0.0)
            }
        }
        val closed = if (points.first() == points.last()) sides else sides + Segment.LineTo(points.first())
        return ProfileLoop.Path(points.first(), closed).reversed()
    }

    fun turn(hub: Hub, limit: Double, hidden: Face?, name: String): Body? {
        val meridians = hub.section.map { piece(it) ?: return null }.toMutableList()
        val buried = hidden?.let { meridians.getOrNull(hub.section.indexOf(it)) ?: return null }
        if (hub.solidCentre) meridians.add(meridians.size / 2, Meridian(SideLine(Vec2(-1.0, 0.0), 0.0)))
        val profile = path(meridians, buried) { run, trimmed -> joints(run, limit, trimmed) } ?: return null
        val stock = revolved(profile, name)
        if (hub.holes.isEmpty()) return stock
        val low = profile.segments.minOf { it.end.y } - wall
        val high = profile.segments.maxOf { it.end.y } + wall
        val cutters = hub.holes.map { hole ->
            val here = axis.toWorld(Vec3(hole.centre.x, hole.centre.y, low))
            Solids.cylinder(hole.radius, high - low, "$name.${hole.face.name}", axis.copy(origin = here), fit).orFail()
        }
        return Booleans.subtract(stock, Body(cutters.flatMap { it.faces }), fit).orFail()
    }
}

private class PolygonEnds(private val axis: Frame, private val name: String, private val fit: Tolerance) {
    private inner class Cap(val face: Face, val ring: List<Vec2>, val sides: List<Flank>) {
        private val cone = face.surface as Cone
        private val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
        val points = ring.map { p ->
            val start = apex + axis.x * p.x + axis.y * p.y
            Vertex(start + cone.frame.z * (p.length / cone.slope))
        }
        val uses = ring.indices.map { i -> span(i, (i + 1) % ring.size) }

        // A plane parallel to the axis cuts the cone in a hyperbola. Its middle weight is cosh of half the parameter change.
        private fun span(i: Int, j: Int): Coedge {
            val side = sides[i].line
            val h = side.h
            val d = ring[i].length * ring[j].length - (side.n cross ring[i]) * (side.n cross ring[j])
            val square = (1.0 + d / (h * h)) / 2.0
            val base = apex + (axis.x * side.n.x + axis.y * side.n.y) * h
            val middle = base + ((points[i].position + points[j].position) / 2.0 - base) / square
            val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            val poles = listOf(points[i].position, middle, points[j].position)
            val curve = BSplineCurve(2, knots, poles, listOf(1.0, sqrt(square), 1.0))
            return Coedge(Edge(curve, 0.0, 1.0, points[i], points[j]), true)
        }

        fun trimmed(mask: Face, lower: Boolean): Face {
            val loop = if (lower) Loop(uses).reversed() else Loop(uses)
            val maskEdges = mask.edges.toCollection(LinkedHashSet())
            return face.withLoops(face.loops.map { old -> if (old.coedges.any { it.edge in maskEdges }) loop else old })
        }
    }

    private fun rise(start: Vertex, end: Vertex): Coedge {
        val delta = end.position - start.position
        return Coedge(Edge(Line(start.position, axis.z), 0.0, delta dot axis.z, start, end), true)
    }

    private fun panels(lower: Cap, upper: Cap): List<Face>? {
        val rises = lower.points.zip(upper.points, ::rise)
        if (rises.any { it.edge.end <= fit.linear }) return null
        return lower.sides.mapIndexed { i, flank ->
            val j = (i + 1) % rises.size
            val loop = Loop(listOf(lower.uses[i], rises[j], upper.uses[i].reversed(), rises[i].reversed()))
            val normal = axis.x * flank.line.n.x + axis.y * flank.line.n.y
            val plane = Plane(Frame(lower.points[i].position, axis.z cross normal, axis.z))
            Face(plane, true, listOf(loop), FaceName("$name.${flank.face.name.value}"))
        }
    }

    fun fit(body: Body, cut: Body, sides: List<Flank>, ring: List<Vec2>): Body? {
        val mask = cut.faceNamed(FaceName("$name.${ExtrusionRoles.side(0, 0)}")) ?: return null
        val ends = cut.facesBeside(mask).sortedBy { it.normalAt(it.edges.first().midpoint) dot axis.z }
        if (ends.size != 2 || ends.any { it.surface !is Cone }) return null
        val low = Cap(ends.first(), ring, sides)
        val high = Cap(ends.last(), ring, sides)
        val flats = panels(low, high) ?: return null
        val hole = cut.faces.mapNotNull {
            when (it) {
                mask -> null
                low.face -> low.trimmed(mask, true)
                high.face -> high.trimmed(mask, false)
                else -> it
            }
        }
        val cavity = (hole + flats).map { face ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)
        }
        return carriedBody(body, emptyMap(), cavity)
    }
}
