package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.spanAlong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

// Axial displacement toward the narrow end of a bore when its conical wall moves along its normal.
internal fun boreReach(cone: Cone, thickness: Double): Double = thickness * (cone.slope / hypot(1.0, cone.slope))

internal class TaperedRims(private val open: Set<FaceName>, private val fit: Tolerance, facesOn: (Edge) -> List<Face>) {
    class Section(val profile: Profile, val start: Double, val sweep: Double)

    // Both ends of a taper are read again where only one of them is stopped: each edge is looked up once.
    private val known = LinkedHashMap<Edge, List<Face>>()
    private val incident = { edge: Edge -> known.getOrPut(edge) { facesOn(edge) } }

    val bores = BoreEnds(open, fit, incident)
    val lands = BoreLands(open, fit, incident)
    val shoulders = ConeShoulders(open, fit, incident)
    val slots = BallSlots(open, fit, incident)

    // At a split lip a small flat between the two conical faces can lie wholly inside the wall.
    fun underCorners(face: Face, cone: Cone, t: Double): List<Vec3> = face.edges.flatMap { arc ->
        val rim = circle(arc, cone)
        val across = incident(arc).singleOrNull { it !== face && it.name !in open && !it.forward && it.surface is Cone }
        if (rim == null || arc.isClosed || across == null) emptyList() else underCorners(arc, rim, across, t)
    }

    private fun underCorners(arc: Edge, rim: Circle, across: Face, t: Double): List<Vec3> {
        val ends = setOf(arc.startVertex, arc.endVertex)
        val triangle = 3
        val sides = across.edges.filter { it !== arc && (it.startVertex in ends || it.endVertex in ends) }
        val flats = sides.flatMap(incident).distinct().filter { it.surface is Plane && it.edges.size == triangle && it.name !in open }
        return flats.flatMap { flat ->
            val points = flat.edges.map { it.startVertex.position } + flat.edges.map { it.endVertex.position }
            points.distinct().takeIf {
                it.all { p -> arc.distanceTo(p) <= t && abs((p - rim.frame.origin) dot rim.frame.z) <= fit.linear }
            }.orEmpty()
        }
    }

    private class Rim(val edge: Edge, val circle: Circle, val cone: Cone) {
        val use = Coedge(edge, (circle.frame.z dot cone.frame.z) > 0.0)
        val sweep = edge.end - edge.start
        val radius = circle.radius
        val height = (circle.frame.origin - cone.frame.origin) dot cone.frame.z
        val start get() = if (edge.isClosed) 0.0 else cone.parameters(use.startVertex.position).x
        val radial get() = (use.startVertex.position - circle.frame.origin).normalized()
    }

    // A fixed-height cut can miss both ends of the offset cone even when both normal offsets still clear the axis.
    fun normalSection(cone: Cone, profile: List<Vec2>, thickness: Double): Profile? {
        if (profile.first().x != 0.0 || profile.last().x != 0.0) return null
        val scale = hypot(1.0, cone.slope)
        val a = profile.first().y
        val b = profile.last().y
        val start = Vec2(cone.radius + cone.slope * a, a)
        val end = Vec2(cone.radius + cone.slope * b, b)
        val normal = Vec2(1.0, -cone.slope) * (1.0 / scale)
        if (minOf(start.x, end.x) - thickness / scale <= fit.linear) return null
        val back = (profile[1].x - start.x) / scale
        return Profile.polygon(listOf(start - normal * thickness, start + normal * back, end + normal * back, end - normal * thickness))
    }

    fun joined(wall: Face, span: ClosedFloatingPointRange<Double>, profile: List<Vec2>, thickness: Double): List<Vec2> {
        val cone = wall.surface as? Cone ?: return profile
        if (wall.name in open || profile.any { it.x <= fit.linear }) return profile
        val circles = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        val limits = listOf(span.start, span.endInclusive).mapNotNull { height ->
            val end = circles.filter { abs(it.height - height) <= fit.linear }
            val neck = (height == span.start) == (cone.slope > 0.0)
            limit(wall, end, thickness, neck)
        }
        if (limits.isEmpty()) {
            val lip = if (cone.slope > 0) span.endInclusive else span.start
            val end = circles.filter { abs(it.height - lip) <= fit.linear }
            return splitLip(wall, end, profile, thickness) ?: bores.shoulder(wall, cone, thickness, profile) ?: profile
        }
        val outline = trimmed(profile, span, limits) ?: return profile
        return seated(wall, cone, thickness, outline, limits)
    }

    fun joined(walls: List<Face>, cone: Cone, span: ClosedFloatingPointRange<Double>, profile: List<Vec2>): List<Vec2> {
        if (walls.size < 2 || profile.any { it.x <= fit.linear }) return profile
        if (walls.any { !it.forward || it.name in open }) return profile
        val limits = listOf(span.start, span.endInclusive).mapNotNull { height ->
            val ends = walls.mapNotNull { wall -> tangentEnd(wall, cone, height) }
            if (ends.size == walls.size) parallel(ends.first(), cone.slope) else null
        }
        return trimmed(profile, span, limits) ?: profile
    }

    fun atBore(walls: List<Face>, cone: Cone, span: ClosedFloatingPointRange<Double>, profile: List<Vec2>, wall: Double): List<Vec2>? {
        if (walls.isEmpty() || abs(cone.slope) <= fit.angular) return null
        if (walls.any { it.forward || it.name in open }) return null
        val neck = if (cone.slope > 0.0) span.start else span.endInclusive
        val heights = walls.flatMap { face ->
            val ends = face.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
                .filter { abs(it.height - neck) <= fit.linear }
            if (ends.isEmpty()) return null
            ends.map { rim -> boreHeight(face, rim, wall) ?: return null }
        }
        val height = heights.first()
        val end = Limit(neck) { p -> Vec2(p.x + cone.slope * (height - p.y), height) }
        return if (heights.all { abs(it - height) <= fit.linear }) trimmed(profile, span, listOf(end)) else null
    }

    private fun boreHeight(face: Face, rim: Rim, wall: Double): Double? {
        val roll = neighbour(face, rim)?.takeIf { it.name !in open } ?: return null
        if (roll.surface is Plane) return floorHeight(roll, rim, wall)
        if (!roll.forward) return null
        val round = roll.surface as? Torus ?: return null
        if (round.minor > wall || !tangent(face, rim, roll)) return null
        val edge = roll.edges.singleOrNull { edge ->
            val arc = circle(edge, rim.cone)
            arc != null && abs(arc.radius - (round.major - round.minor)) <= fit.linear
        } ?: return null
        val bore = incident(edge).singleOrNull { it !== roll && !it.forward && it.name !in open } ?: return null
        return boreIntersection(bore, edge, rim.cone, wall)
    }

    // A polygonal socket leaves a circular segment at the narrow end of each countersink sector.
    private fun floorHeight(seat: Face, rim: Rim, wall: Double): Double? {
        if (seat.edges.size != 2 || seat.edges.none { it.curve is Line }) return null
        val cone = rim.cone
        val normal = seat.normalAtMiddleOf(rim.edge)
        if ((normal cross cone.frame.z).length > fit.angular || (normal dot cone.frame.z) * cone.slope <= 0.0) return null
        if (abs(cone.signedDistance(rim.edge.midpoint)) > fit.linear) return null
        return rim.height - sign(cone.slope) * wall
    }

    // Once the round is consumed, the offset cone meets the offset cylinder at its bore radius plus the wall.
    private fun boreIntersection(bore: Face, edge: Edge, cone: Cone, wall: Double): Double? {
        val tube = bore.surface as? Cylinder ?: return null
        val axis = cone.frame.z
        val aligned = (tube.frame.z cross axis).length <= fit.angular && cone.frame.offAxis(tube.frame.origin) <= fit.linear
        if (!aligned || abs(tube.signedDistance(edge.midpoint)) > fit.linear) return null
        val height = (tube.radius + wall - cone.radius - wall * hypot(1.0, cone.slope)) / cone.slope
        val bounds = bore.spanAlong(axis) ?: return null
        val at = height + (cone.frame.origin dot axis)
        val point = edge.midpoint + axis * (at - (edge.midpoint dot axis))
        return height.takeIf { at in bounds && bore.locate(point, fit) != Containment.OUTSIDE }
    }

    private fun tangentEnd(wall: Face, cone: Cone, height: Double): Rim? {
        val arcs = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        val end = arcs.filter { abs(it.height - height) <= fit.linear }
        val smooth = end.all { arc ->
            val mate = neighbour(wall, arc)
            mate != null && tangent(wall, arc, mate)
        }
        return end.firstOrNull()?.takeIf { smooth }
    }

    private fun trimmed(profile: List<Vec2>, span: ClosedFloatingPointRange<Double>, limits: List<Limit>): List<Vec2>? {
        if (limits.isEmpty()) return profile
        val points = profile.map { p ->
            val end = if (p.y <= span.start) span.start else span.endInclusive
            val trim = limits.singleOrNull { abs(it.height - end) <= fit.linear }
            trim?.shift(p) ?: p
        }
        return points.takeIf(::ordered)
    }

    private fun seated(wall: Face, cone: Cone, t: Double, outline: List<Vec2>, limits: List<Limit>): List<Vec2> {
        val stopped = limits.size == 2 && limits.any { it.onBore }
        return when {
            stopped -> bores.taper(wall, cone, t, outline) ?: outline
            wall.forward && limits.size == 1 -> bores.shoulder(wall, cone, t, outline) ?: outline
            else -> outline
        }
    }

    private fun splitLip(wall: Face, end: List<Rim>, profile: List<Vec2>, thickness: Double): List<Vec2>? {
        if (wall.forward || end.size < 2 || abs(end.sumOf { it.sweep } - TWO_PI) > fit.angular) return null
        val mates = end.map { rim -> rim to (kept(wall, rim) ?: return null) }
        return if (mates.any { it.second.surface is Plane }) onTube(mates, profile, thickness) else null
    }

    /** The outline [profile] of the wall behind [walls], sectors of a bore's cone, ended on the wall behind the tube it opens onto. */
    fun atLip(walls: List<Face>, cone: Cone, span: ClosedFloatingPointRange<Double>, profile: List<Vec2>, wall: Double): List<Vec2>? {
        if (walls.any { it.forward || it.name in open }) return null
        val lip = if (cone.slope > 0.0) span.endInclusive else span.start
        val mates = walls.flatMap { face ->
            val rims = face.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
            rims.filter { abs(it.height - lip) <= fit.linear }.map { it to (kept(face, it) ?: return null) }
        }
        return onTube(mates, profile, wall)
    }

    private fun kept(wall: Face, rim: Rim): Face? = incident(rim.edge).singleOrNull { it !== wall && it.name !in open }

    // The shifted cone meets the tube within one wall thickness, where the flat sector is already solid.
    private fun onTube(mates: List<Pair<Rim, Face>>, profile: List<Vec2>, thickness: Double): List<Vec2>? {
        val rim = mates.firstOrNull { it.second.surface is Cylinder }?.first ?: return null
        return if (mates.all { fitsLip(it.first, it.second) }) bores.atTube(profile, rim.cone, thickness, rim.radius, rim.height) else null
    }

    private fun fitsLip(rim: Rim, mate: Face): Boolean {
        val cone = rim.cone
        val radius = cone.radius + cone.slope * rim.height
        if (abs(radius - rim.radius) > fit.linear) return false
        val normal = mate.normalAtMiddleOf(rim.edge)
        return when (val side = mate.surface) {
            is Cylinder -> !mate.forward && (side.frame.z cross cone.frame.z).length <= fit.angular && coaxial(side, rim.circle)
            is Plane -> (normal cross cone.frame.z).length <= fit.angular && (normal dot cone.frame.z) * cone.slope > 0.0
            else -> false
        }
    }

    private fun ordered(points: List<Vec2>): Boolean =
        points.all { it.x > fit.linear } && points.first().y < points.last().y && points[1].y < points[2].y

    private class Limit(val height: Double, val onBore: Boolean = false, val shift: (Vec2) -> Vec2)

    private fun limit(wall: Face, end: List<Rim>, thickness: Double, neck: Boolean): Limit? {
        val rim = end.firstOrNull() ?: return null
        val mates = end.map { arc -> neighbour(wall, arc) ?: return null }
        val cylinder = wall.forward != neck && end.indices.all {
            mates[it].forward == wall.forward && reachesCylinder(end[it], mates[it], thickness)
        }
        return when {
            cylinder -> parallel(rim, 0.0)
            end.indices.all { tangent(wall, end[it], mates[it]) } -> parallel(rim, rim.cone.slope)
            end.size != 1 -> null
            !rim.edge.isClosed -> cornerLimit(wall, rim, mates.first(), thickness.takeIf { neck })
            wall.forward && !neck && mates.first().surface is Plane -> shoulder(rim, mates.first(), thickness)
            else -> closedLimit(wall, rim, mates.first(), thickness.takeIf { neck })
        }
    }

    private fun cornerLimit(wall: Face, rim: Rim, mate: Face, neckWall: Double?): Limit? {
        if (wall.forward || neckWall == null || mate.surface !is Plane) return null
        val loop = wall.loops.singleOrNull() ?: return null
        val (sides, ends) = loop.coedges.partition { it.edge.curve is Line }
        val betweenFlats = sides.size == 2 && ends.size == 2 && ends.all { it.edge.curve is Circle } && sides.all { use ->
            val edge = use.edge
            val flat = incident(edge).singleOrNull { it !== wall && it.name !in open && it.surface is Plane }
            flat != null && (wall.normalAtMiddleOf(edge) - flat.normalAtMiddleOf(edge)).length <= fit.angular
        }
        return if (betweenFlats) atPlane(rim, mate, neckWall) else null
    }

    private fun shoulder(rim: Rim, mate: Face, thickness: Double): Limit? {
        val cone = rim.cone
        val normal = mate.normalAtMiddleOf(rim.edge)
        val axis = cone.frame.z
        val outward = normal dot axis
        val aligned = (normal cross axis).length <= fit.angular && outward * cone.slope < 0.0
        val seat = mate.loops.any { it.coedges.singleOrNull()?.edge === rim.edge }
        if (!aligned || !seat || abs(cone.signedDistance(rim.edge.midpoint)) > fit.linear) return null
        val end = rim.height - sign(outward) * thickness
        return Limit(rim.height) { p -> Vec2(p.x + cone.slope * (end - p.y), end) }
    }

    private fun closedLimit(wall: Face, rim: Rim, mate: Face, neckWall: Double?): Limit? {
        val other = mate.surface
        return when {
            other is Plane && !wall.forward && neckWall != null -> atPlane(rim, mate, neckWall)
            other is Cylinder && !wall.forward && neckWall == null -> Limit(rim.height, onBore = true) { it }
            other is Cone && wall.forward == mate.forward && shared(rim, other) ->
                parallel(rim, other.slope * sign(rim.cone.frame.z dot other.frame.z))
            else -> null
        }
    }

    private fun reachesCylinder(rim: Rim, side: Face, thickness: Double): Boolean {
        val cone = rim.cone
        val slope = abs(cone.slope)
        val reach = thickness * slope / (hypot(1.0, slope) + 1.0)
        val radius = cone.radius + cone.slope * rim.height
        if (reach <= fit.linear || abs(radius - rim.radius) > fit.linear) return false
        val tube = side.surface as? Cylinder ?: return extrudedRim(side, rim, reach)
        return alongTube(tube, side, rim, thickness, reach)
    }

    private fun alongTube(tube: Cylinder, side: Face, rim: Rim, thickness: Double, reach: Double): Boolean {
        val cone = rim.cone
        val parallel = (tube.frame.z cross cone.frame.z).length <= fit.angular
        if (!parallel || !coaxial(tube, rim.circle)) return false
        val limit = shaftLimit(side, rim, thickness)
        return if (limit == null) {
            coversBand(side, rim, reach)
        } else {
            direction(side, cone) * (limit - rim.height) > reach + fit.linear
        }
    }

    private fun extrudedRim(side: Face, rim: Rim, reach: Double): Boolean {
        if (!rim.edge.isClosed) return false
        val surface = side.surface as? BSplineSurface ?: return false
        val far = side.edges.singleOrNull { it !== rim.edge && it.isClosed } ?: return false
        val other = circle(far, rim.cone) ?: return false
        if (!boundedByRims(side, rim.edge, far)) return false
        val axis = rim.cone.frame.z * direction(side, rim.cone)
        val depth = (other.frame.origin - rim.circle.frame.origin) dot axis
        val same = abs(other.radius - rim.radius) <= fit.linear && depth > reach + fit.linear
        return same && translates(surface, rim.circle.frame.origin, axis, depth)
    }

    private fun boundedByRims(side: Face, near: Edge, far: Edge): Boolean {
        val ends = setOf(near, far)
        if (side.loops.size == ends.size) return side.loops.all { it.coedges.singleOrNull()?.edge in ends }
        val loop = side.loops.singleOrNull() ?: return false
        val seam = loop.coedges.filter { it.edge !in ends }
        return seam.isEmpty() || (seam.size == 2 && seam.first().edge === seam.last().edge)
    }

    // Equal weights along every generator carry the whole circular trim to the other end.
    private fun translates(surface: BSplineSurface, origin: Vec3, axis: Vec3, depth: Double): Boolean {
        if (surface.degreeV != 1) return false
        val start = surface.net.first().first()
        val height = (start - origin) dot axis
        if (abs(height) > fit.linear && abs(height - depth) > fit.linear) return false
        val travel = axis * if (abs(height) <= fit.linear) depth else -depth
        return surface.net.indices.all { i ->
            val row = surface.net[i]
            val weights = surface.weights?.get(i)
            val straight = row.size == 2 && weights?.first() == weights?.last()
            straight && (row.last() - row.first()).distanceTo(travel) <= fit.linear && abs((row.first() - start) dot axis) <= fit.linear
        }
    }

    // The open strip is connected. With no trim entering it, one interior point proves the entire crossing.
    private fun coversBand(side: Face, rim: Rim, reach: Double): Boolean {
        if (rim.edge.isClosed || rim.sweep > PI) return false
        val z = rim.cone.frame.z
        val axis = z * direction(side, rim.cone)
        val origin = rim.circle.frame.origin
        val start = z cross rim.radial
        val end = (rim.use.endVertex.position - origin).normalized() cross z
        val band = side.edgeTree.overlapping(rim.edge.bounds, reach + fit.linear)
        val clear = band.all { i ->
            val edge = side.edges[i]
            edge === rim.edge || edge.behind(origin, axis) || edge.behind(origin + axis * reach, -axis, -fit.linear) ||
                edge.behind(origin, start) || edge.behind(origin, end)
        }
        return clear && side.locate(rim.edge.midpoint + axis * (reach / 2), fit) == Containment.INSIDE
    }

    private fun Edge.behind(origin: Vec3, axis: Vec3, allowance: Double = fit.linear): Boolean {
        fun inside(point: Vec3) = ((point - origin) dot axis) <= allowance
        return inside(startVertex.position) && inside(endVertex.position) &&
            inside(curve.point(start)) && inside(curve.point(end)) && extremes(axis).all { inside(curve.point(it)) }
    }

    private fun direction(side: Face, cone: Cone) = sign(if (side.forward) cone.slope else -cone.slope)

    private fun neighbour(wall: Face, arc: Rim): Face? {
        val mate = incident(arc.edge).singleOrNull { it !== wall } ?: return null
        if (mate.name !in open) return mate
        return mate.takeIf { tangent(wall, arc, it) && continued(it, arc.edge) }
    }

    private fun continued(round: Face, rim: Edge): Boolean {
        val torus = round.surface as Torus
        return round.edges.any { edge ->
            val circle = edge.curve as? Circle ?: return@any false
            val endpoint = listOf(edge.startVertex, edge.endVertex).any { it === rim.startVertex || it === rim.endVertex }
            if (!endpoint || edge === rim || abs(circle.radius - torus.minor) > fit.linear) return@any false
            val next = incident(edge).singleOrNull { it !== round && it.name !in open } ?: return@any false
            val cylinder = next.surface as? Cylinder ?: return@any false
            abs(cylinder.radius - torus.minor) <= fit.linear &&
                (next.normalAtMiddleOf(edge) - round.normalAtMiddleOf(edge)).length <= fit.angular
        }
    }

    private fun tangent(wall: Face, arc: Rim, mate: Face): Boolean {
        val torus = mate.surface as? Torus ?: return false
        val cone = arc.cone
        val axis = cone.frame.z
        val offset = torus.frame.origin - cone.frame.origin
        if ((axis cross torus.frame.z).length > fit.angular || (offset cross axis).length > fit.linear) return false
        val angle = (mate.normalAtMiddleOf(arc.edge) - wall.normalAtMiddleOf(arc.edge)).length
        return angle <= fit.angular && abs(cone.radius + cone.slope * arc.height - arc.radius) <= fit.linear
    }

    fun fixedJunction(wall: Face, thickness: Double): Boolean {
        val cone = wall.surface as? Cone ?: return false
        return wall.edges.any { edge ->
            val circle = circle(edge, cone) ?: return@any false
            val mate = incident(edge).singleOrNull { it !== wall && it.name !in open } ?: return@any false
            mate.forward == wall.forward && fixedAt(Rim(edge, circle, cone), mate, thickness)
        }
    }

    private fun fixedAt(rim: Rim, mate: Face, thickness: Double): Boolean {
        val other = mate.surface as? Cone ?: return false
        val cone = rim.cone
        val slope = other.slope * sign(cone.frame.z dot other.frame.z)
        val stays = slope * cone.slope < 0.0 && abs(intersectionRate(cone.slope, slope)) * thickness <= fit.linear
        return stays && shared(rim, other)
    }

    private fun intersectionRate(first: Double, second: Double): Double = (first + second) / (hypot(1.0, first) + hypot(1.0, second))

    private fun parallel(rim: Rim, slope: Double): Limit {
        val cone = rim.cone
        val scale = hypot(1.0, cone.slope)
        // The difference of the two offset radii divided by the slope difference, rationalised for nearly equal slopes.
        val rate = intersectionRate(cone.slope, slope)
        return Limit(rim.height) { p ->
            val by = p.x - (cone.radius + cone.slope * p.y)
            val end = rim.height - rate * (by / scale)
            Vec2(cone.radius + cone.slope * end + by, end)
        }
    }

    private fun shared(rim: Rim, other: Cone): Boolean {
        val circle = circle(rim.edge, other) ?: return false
        val here = rim.cone.radius + rim.cone.slope * rim.height
        val there = other.radius + other.slope * Rim(rim.edge, circle, other).height
        return abs(here - there) <= fit.linear && abs(here - rim.radius) <= fit.linear && abs(there - rim.radius) <= fit.linear
    }

    private fun atPlane(rim: Rim, mate: Face, thickness: Double): Limit? {
        val cone = rim.cone
        val axis = cone.frame.z
        val normal = mate.normalAtMiddleOf(rim.edge)
        if ((normal cross axis).length > fit.angular || (normal dot axis) * cone.slope <= 0.0) return null
        val end = rim.height - sign(cone.slope) * thickness
        return Limit(rim.height) { p -> Vec2(p.x + cone.slope * (end - p.y), end) }
    }

    fun followsCylinderSides(face: Face): Boolean {
        val cylinder = face.surface as? Cylinder ?: return false
        val loop = face.loops.singleOrNull() ?: return false
        val (sides, ends) = loop.coedges.partition { it.edge.curve is Line }
        if (sides.size != 2 || ends.size != 2) return false
        return ends.all { it.edge.curve is Circle && !it.edge.isClosed } && sides.all { use ->
            val edge = use.edge
            val line = edge.curve as? Line ?: return@all false
            if ((line.direction cross cylinder.frame.z).length > fit.angular) return@all false
            val near = incident(edge).singleOrNull { it !== face && it.name !in open } ?: return@all false
            val round = near.surface as? Cylinder ?: return@all false
            (cylinder.frame.z cross round.frame.z).length <= fit.angular &&
                (near.normalAtMiddleOf(edge) - face.normalAtMiddleOf(edge)).length <= fit.angular
        }
    }

    fun section(wall: Face, thickness: Double): Section? {
        val cone = wall.surface as? Cone ?: return null
        val pair = ends(wall, cone, thickness) ?: return clipped(wall, cone, thickness)
        val (neck, lip) = pair
        val tube = incident(neck.edge).singleOrNull { it !== wall }?.takeIf { it.forward == wall.forward }
        val offset = if (wall.forward) -thickness else thickness
        return tube?.let { section(it, neck, lip, offset) }
    }

    fun interrupted(walls: List<Face>, cone: Cone, t: Double): Profile? {
        if (walls.size < 2 || abs(cone.slope) <= fit.angular) return null
        val ends = walls.map { cutEnd(it, cone, t) ?: return null }
        val (neck, lip) = ends.first()
        if (ends.any { (a, b) -> abs(neck.height - a.height) > fit.linear || abs(lip.height - b.height) > fit.linear }) return null
        val slope = abs(cone.slope)
        val scale = hypot(1.0, slope)
        val sense = sign(cone.slope)
        val shoulder = neck.height + sense * t * slope / (scale + 1.0)
        val floor = lip.height + sense * t
        val r = neck.radius - t
        val s = lip.radius - t / (scale + slope)
        if (s <= fit.linear || r - s <= fit.linear || (shoulder - floor) * sense <= fit.linear) return null
        val outline = listOf(
            Vec2(r, shoulder),
            Vec2(s, floor),
            Vec2(s, lip.height),
            Vec2(neck.radius, lip.height),
            Vec2(neck.radius, shoulder),
        )
        return Profile.polygon(if (sense > 0) outline else outline.asReversed())
    }

    private fun cutEnd(wall: Face, cone: Cone, t: Double): Pair<Rim, Rim>? {
        if (!wall.forward || wall.name in open || wall.loops.size != 1) return null
        val arcs = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        if (arcs.size != 2 || arcs.any { it.edge.isClosed }) return null
        if (arcs.any { abs(it.radius - cone.radius - cone.slope * it.height) > fit.linear }) return null
        val (neck, lip) = arcs.sortedByDescending { it.radius }
        val ends = onShaft(wall, neck, t) && onEnd(wall, lip)
        return (neck to lip).takeIf { ends && betweenCylinders(wall, neck, lip) }
    }

    private fun onEnd(wall: Face, lip: Rim): Boolean {
        val top = incident(lip.edge).singleOrNull { it !== wall && it.name !in open } ?: return false
        val normal = top.normalAtMiddleOf(lip.edge)
        val axis = lip.cone.frame.z
        return top.surface is Plane && (normal cross axis).length <= fit.angular && (normal dot axis) * lip.cone.slope < 0.0
    }

    private fun onShaft(wall: Face, neck: Rim, t: Double): Boolean {
        val tube = incident(neck.edge).singleOrNull { it !== wall && it.forward && it.name !in open } ?: return false
        val shaft = tube.surface as? Cylinder ?: return false
        val cone = neck.cone
        val aligned = (shaft.frame.z cross cone.frame.z).length <= fit.angular && coaxial(shaft, neck.circle)
        val reach = t * abs(cone.slope) / (hypot(1.0, cone.slope) + 1.0)
        val limit = shaftLimit(tube, neck, t)
        return aligned && limit != null && (limit - neck.height) * sign(cone.slope) > reach + fit.linear
    }

    private fun betweenCylinders(wall: Face, neck: Rim, lip: Rim): Boolean =
        wall.edges.filter { it !== neck.edge && it !== lip.edge }.let { sides ->
            sides.size == 2 && sides.all { edge ->
                val other = incident(edge).singleOrNull { it !== wall }?.surface as? Cylinder
                other != null && (other.frame.z cross neck.cone.frame.z).length <= fit.angular
            }
        }

    private fun clipped(wall: Face, cone: Cone, t: Double): Section? {
        val sector = wall.forward && wall.name !in open && wall.loops.size == 1
        if (!sector || abs(cone.slope) <= fit.angular) return null
        val arcs = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        if (arcs.size != 2 || arcs.any { it.edge.isClosed }) return null
        val (neck, lip) = arcs.sortedByDescending { it.radius }
        val sides = wall.edges.filter { it !== neck.edge && it !== lip.edge }
        val top = incident(lip.edge).singleOrNull { it !== wall }
        val flat = top?.surface is Plane && (top.normalAtMiddleOf(lip.edge) cross cone.frame.z).length <= fit.angular
        return if (flat && sides.size == 2 && clippedSides(wall, neck, lip, sides)) crossing(wall, neck, lip, t) else null
    }

    private fun clippedSides(wall: Face, neck: Rim, lip: Rim, sides: List<Edge>): Boolean {
        val joins = listOf(neck.use.startVertex to lip.use.startVertex, neck.use.endVertex to lip.use.endVertex)
        return sides.all { edge ->
            val neighbour = incident(edge).singleOrNull { it !== wall }
            val across = joins.any { (a, b) ->
                (a === edge.startVertex && b === edge.endVertex) || (a === edge.endVertex && b === edge.startVertex)
            }
            across && edge.curve is Line && neighbour?.surface is Plane && neighbour.name !in open
        }
    }

    private fun crossing(wall: Face, neck: Rim, lip: Rim, t: Double): Section? {
        val cone = neck.cone
        val tube = incident(neck.edge).singleOrNull { it !== wall }?.takeIf { it.forward && it.name !in open }
        val shaft = tube?.surface as? Cylinder ?: return null
        val join = (shaft.radius - cone.radius) / cone.slope
        val aligned = (shaft.frame.z cross cone.frame.z).length <= fit.angular && coaxial(shaft, neck.circle)
        val radii = abs(join - neck.height) <= fit.linear && abs(cone.radius + cone.slope * lip.height - lip.radius) <= fit.linear
        // The foot of the inward normal at the old cylinder end must still lie on the bevel.
        val depth = (join - lip.height) * sign(cone.slope)
        if (!aligned || !radii || depth < t * abs(cone.slope) / hypot(1.0, cone.slope)) return null
        val outline = shaftLimit(tube, neck, t)?.let { profile(cone, shaft.radius, join to lip.height, -t, it) }
        return outline?.let { covering(neck, lip, it) }
    }

    private fun shaftLimit(tube: Face, neck: Rim, t: Double): Double? {
        val slope = neck.cone.slope
        val reach = t * abs(slope) / (hypot(1.0, slope) + 1.0)
        val band = tube.edgeTree.overlapping(neck.edge.bounds, reach + fit.linear)
        val sides = band.map { tube.edges[it] }.filter { it !== neck.edge }
        val direction = direction(tube, neck.cone)
        val axis = neck.cone.frame.z * direction
        if (neck.edge.isClosed) {
            val travel = tube.edges.maxOf { (it.startVertex.position - neck.circle.frame.origin) dot axis }
            return if (sides.isEmpty()) neck.height + direction * travel else null
        }
        if (sides.size != 2) return null
        val travel = listOf(neck.use.startVertex, neck.use.endVertex).mapNotNull { v ->
            val edge = sides.singleOrNull { it.startVertex === v || it.endVertex === v }
            val line = edge?.curve as? Line
            if (edge == null || line == null || (line.direction cross axis).length > fit.angular) {
                null
            } else {
                val other = if (edge.startVertex === v) edge.endVertex else edge.startVertex
                (other.position - v.position) dot axis
            }
        }
        return if (travel.size == 2) neck.height + direction * travel.min() else null
    }

    private fun covering(neck: Rim, lip: Rim, profile: Profile): Section? {
        // Longitude on each straight side is monotone. Include the extreme of both arcs even across the seam.
        val from = wrapped(lip.start, neck.start - PI, TWO_PI)
        val lo = minOf(neck.start, from)
        val hi = maxOf(neck.start + neck.sweep, from + lip.sweep)
        val shared = minOf(neck.start + neck.sweep, from + lip.sweep) - maxOf(neck.start, from)
        val sweep = hi - lo
        return Section(profile, lo, sweep).takeIf { shared * lip.radius > fit.linear && sweep < TWO_PI }
    }

    private fun section(tube: Face, neck: Rim, lip: Rim, offset: Double): Section? {
        val cone = neck.cone
        val shaft = tube.surface as? Cylinder ?: return null
        val other = rims(tube, cone)?.singleOrNull { it.edge !== neck.edge } ?: return null
        val aligned = (shaft.frame.z cross cone.frame.z).length <= fit.angular
        val closed = tube.name !in open && aligned && coaxial(shaft, neck.circle, other.circle)
        val join = neck.height + (shaft.radius - (cone.radius + cone.slope * neck.height)) / cone.slope
        val held = abs(join - neck.height) <= fit.linear && abs(join - lip.height) > fit.linear
        val cut = if (closed && held) profile(cone, shaft.radius, join to lip.height, offset, other.height) else null
        return cut?.let { Section(it, neck.start, neck.sweep) }
    }

    private fun profile(cone: Cone, r: Double, heights: Pair<Double, Double>, thickness: Double, limit: Double): Profile? {
        val (join, end) = heights
        val scale = hypot(1.0, cone.slope)
        // The cone grows by thickness times scale at fixed height. The difference over slope gives the axial shift.
        val start = join - thickness * cone.slope / (scale + 1.0)
        if ((start - limit) * sign(cone.slope * thickness) <= fit.linear) return null
        val mouth = cone.radius + cone.slope * end
        if (mouth + thickness * scale <= fit.linear) return null
        val outline = listOf(
            Vec2(r, start),
            Vec2(r + thickness, start),
            Vec2(mouth + thickness * scale, end),
            Vec2(mouth, end),
            Vec2(r, join),
        )
        return Profile.polygon(if (start < end) outline else outline.asReversed())
    }

    private fun ends(wall: Face, cone: Cone, thickness: Double): Pair<Rim, Rim>? {
        if (abs(cone.slope) <= fit.angular) return null
        val rims = rims(wall, cone)?.sortedBy { it.radius } ?: return null
        val (neck, lip) = if (wall.forward) rims.asReversed() else rims
        val top = incident(lip.edge).singleOrNull { it !== wall }
        val span = (lip.height - neck.height) * cone.slope
        val atNeck = cone.radius + cone.slope * neck.height
        val radii = abs(span - (lip.radius - neck.radius)) <= fit.linear && abs(atNeck - neck.radius) <= fit.linear
        val fits = radii && abs(span) > fit.linear
        return (neck to lip).takeIf { fits && top != null && reaches(top, lip.edge, cone, span, thickness) }
    }

    private fun reaches(top: Face, mouth: Edge, cone: Cone, span: Double, wall: Double): Boolean {
        val outward = top.normalAtMiddleOf(mouth)
        val slope = abs(cone.slope)
        val rise = abs(span) / slope
        val shifted = wall * slope / (hypot(1.0, slope) + 1.0)
        val survives = mouth.isClosed && span > fit.linear && rise - wall + shifted > fit.linear
        val flat = top.surface is Plane && (outward cross cone.frame.z).length <= fit.angular
        val facing = (outward dot cone.frame.z) * cone.slope * span > 0.0
        val reaches = top.name in open || survives
        return flat && facing && reaches
    }

    private fun coaxial(shaft: Cylinder, vararg rims: Circle): Boolean = rims.all { rim ->
        val offset = shaft.frame.origin - rim.frame.origin
        abs(shaft.radius - rim.radius) <= fit.linear && (offset cross shaft.frame.z).length <= fit.linear
    }

    private fun rims(wall: Face, cone: Cone): List<Rim>? {
        val rims = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        if (rims.size != 2) return null
        val (a, b) = rims
        val sides = wall.edges.filter { it !== a.edge && it !== b.edge }
        val complete = a.edge.isClosed && b.edge.isClosed && sides.isEmpty()
        return rims.takeIf { complete || sector(wall, a, b, sides) }
    }

    // Both arcs of a sector end in the same pair of radial planes.
    private fun sector(wall: Face, a: Rim, b: Rim, sides: List<Edge>): Boolean {
        if (a.edge.isClosed || b.edge.isClosed || sides.size != 2) return false
        val radius = maxOf(a.radius, b.radius)
        val same = abs(a.sweep - b.sweep) * radius <= fit.linear && a.radial.distanceTo(b.radial) * radius <= fit.linear
        return same && sides.all { edge ->
            val neighbour = incident(edge).singleOrNull { it !== wall }
            val plane = neighbour?.surface as? Plane
            edge.curve is Line && plane != null && radialPlane(plane, a.cone)
        }
    }

    private fun radialPlane(plane: Plane, cone: Cone): Boolean =
        abs(plane.signedDistance(cone.frame.origin)) <= fit.linear && abs(plane.frame.z dot cone.frame.z) <= fit.angular

    private fun circle(edge: Edge, cone: Cone): Circle? {
        val rim = edge.curve as? Circle ?: return null
        val sweep = edge.end - edge.start
        val valid = if (edge.isClosed) abs(sweep - rim.period) <= fit.angular else sweep > 0.0 && sweep < rim.period
        if (!valid) return null
        val axis = cone.frame.z
        val offset = rim.frame.origin - cone.frame.origin
        return rim.takeIf {
            (rim.frame.z cross axis).length <= fit.angular && (offset cross axis).length <= fit.linear
        }
    }
}
