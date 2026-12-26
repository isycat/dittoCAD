package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.hypot

internal class ShellSeams(private val move: OffsetMove, private val fit: Tolerance) : SurfaceMove by move {
    override fun goneAlike(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? {
        if (a !== b || edge.isClosed || move.distanceOf(a) == 0.0) return null
        val seam = (a.surface as? BSplineSurface)?.seam ?: return null
        // The first control row continues the seam where its trimmed edge stops.
        val full = if (seam.degree == 1) straight(a, seam) else ContactCurve(seam, move.surfaceOf(a))
        val before = seam.parameter(edge.endVertex.position) - seam.parameter(edge.startVertex.position)
        return full?.takeIf {
            val after = it.parameter(end) - it.parameter(start)
            before * after > 0.0 && meets(seam, edge.midpoint) && meets(it, start) && meets(it, end)
        }
    }

    // Where both adjoining rows share the tangent plane, the normal is constant along the line.
    private fun straight(face: Face, seam: BSplineCurve): BSplineCurve? {
        val net = (face.surface as BSplineSurface).net
        val origin = seam.points.first()
        val axis = seam.points.last() - origin
        val normal = (net[1].first() - origin) cross axis
        if (normal.length == 0.0 || seam.points.zipWithNext().any { (a, b) -> ((b - a) dot axis) <= 0.0 }) return null
        val straight = seam.points.all { ((it - origin) cross axis).length == 0.0 }
        val across = axis cross normal
        fun onSide(point: Vec3, sign: Double) = ((point - origin) dot normal) == 0.0 && ((point - origin) dot across) * sign > 0.0
        val smooth = net[1].all { onSide(it, 1.0) } && net[net.lastIndex - 1].all { onSide(it, -1.0) }
        if (!straight || !smooth) return null
        val shift = normal.normalized() * (if (face.forward) move.distanceOf(face) else -move.distanceOf(face))
        return BSplineCurve(seam.degree, seam.knots, seam.points.map { it + shift }, seam.weights)
    }

    private fun meets(curve: Curve, point: Vec3) = curve.point(curve.parameter(point)).distanceTo(point) <= fit.linear
}

internal class SeamShell(private val body: Body, asked: Tolerance, private val neighbours: (Face) -> Set<Face> = body::facesBeside) {
    private val fit = asked.over(body)

    fun opened(open: Set<FaceName>, staying: Set<FaceName>, wall: Double, name: String, at: List<Vec3>): Body? {
        if (open.isEmpty()) return closed(wall, name, at)
        val slot = open.singleOrNull()?.let(body::faceCalled) ?: return null
        return if (slot.name in staying) hollow(slot, wall, name, at) else hollowCurved(slot, wall, name, at)
    }

    private fun closed(wall: Double, name: String, at: List<Vec3>): Body? {
        if (body.shelledHeld.value.count != 1 || wall <= fit.linear) return null
        return outcomeOf { selected(body.faces.first(), at)?.let { part -> core(part, wall, name)?.let { lined(part, it) } } }.orNull()
    }

    private fun core(part: Body, wall: Double, name: String): Body? {
        val move = OffsetMove({ -wall }, fit, closing = true)
        val core = ShellChecks(wall, fit).hollow(part, emptyList(), ShellSeams(move, fit), name)
        return core.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun lined(part: Body, core: Body): Body? {
        val walls = core.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        return carriedBody(part, emptyMap(), walls).takeIf { BodyCheck.soundSince(it, listOf(part), fit) }
    }

    private fun hollowCurved(slot: Face, wall: Double, name: String, at: List<Vec3>): Body? {
        val curved = slot.forward && (slot.surface is Cone || slot.surface is Cylinder)
        val ok = curved && body.facesCalled(slot.name).singleOrNull() === slot && wall > fit.linear
        return if (ok) outcomeOf { selected(slot, at)?.let { part -> hollowCurvedPart(part, slot, wall, name) } }.orNull() else null
    }

    private fun hollowCurvedPart(part: Body, slot: Face, wall: Double, name: String): Body? {
        val core = core(part, wall, name)
        val inner = core?.faceNamed(FaceName("$name.${slot.name.value}"))
        val ring = inner?.let { coaxialOpeningRing(slot, it, wall, "$name.open") } ?: return null
        val made = lined(part, core)?.let { Booleans.subtract(it, ring, fit).orFail() }
        return made?.takeIf { !it.isEmpty && opensCurved(it, slot, wall) && BodyCheck.soundSince(it, listOf(part), fit) }
            ?.let { stitchPart(part, it) }
    }

    private fun coaxialAxis(slot: Face, inner: Face): Triple<Frame, Double, Double>? {
        val outer = when (val surface = slot.surface) {
            is Cone -> Triple(surface.frame, surface.radius, surface.slope)
            is Cylinder -> Triple(surface.frame, surface.radius, 0.0)
            else -> null
        } ?: return null
        val innerFrame = when (val surface = inner.surface) {
            is Cone -> surface.frame.takeIf { slot.surface is Cone }
            is Cylinder -> surface.frame.takeIf { slot.surface is Cylinder }
            else -> null
        }
        val aligned = innerFrame != null && (innerFrame.z cross outer.first.z).length <= fit.angular &&
            outer.first.offAxis(innerFrame.origin) <= fit.linear
        return outer.takeIf { aligned }
    }

    private fun coaxialOpeningRing(slot: Face, inner: Face, wall: Double, name: String): Body? {
        val (frame, radius, slope) = coaxialAxis(slot, inner) ?: return null
        val steps = OffsetMove.EDGE_SAMPLES
        val zs = inner.edges.flatMap { e ->
            (0..steps).map { i -> (e.curve.point(e.start + (e.end - e.start) * i / steps) - frame.origin) dot frame.z }
        }
        val z0 = zs.minOrNull()
        val z1 = zs.maxOrNull()
        if (z0 == null || z1 == null || z1 - z0 <= fit.linear) return null
        val scale = hypot(1.0, slope)
        val quarter = 0.25
        val ext = wall * quarter
        val rIn0 = maxOf(0.0, radius + slope * z0 - (wall + ext) * scale)
        val rIn1 = maxOf(0.0, radius + slope * z1 - (wall + ext) * scale)
        val rOut0 = radius + slope * z0 + ext * scale
        val rOut1 = radius + slope * z1 + ext * scale
        val poly = listOf(Vec2(rIn0, z0), Vec2(rOut0, z0), Vec2(rOut1, z1), Vec2(rIn1, z1))
        val valid = rOut0 > rIn0 + fit.linear && rOut1 > rIn1 + fit.linear
        val half = Frame(frame.origin, frame.x, frame.z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return if (valid) Solids.revolve(Profile.polygon(poly), half, axis, TWO_PI, name, fit).orNull() else null
    }

    private fun opensCurved(made: Body, slot: Face, wall: Double): Boolean {
        val half = 0.5
        return slot.interiorPoints().any { p -> made.locate(p - slot.normalAt(p) * (wall * half), fit) == Containment.OUTSIDE }
    }

    private fun stitchPart(part: Body, made: Body): Body? {
        if (part === body) return made
        val left = made.faces.toSet()
        val before = part.faces.toSet()
        val replaced = (before - left).associateWith { emptyList<Face>() }
        return carriedBody(body, replaced, (left - before).toList()).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    fun hollow(slot: Face, wall: Double, name: String, at: List<Vec3>): Body? {
        val outer = mouth(body, slot) ?: return null
        if (body.facesCalled(slot.name).singleOrNull() !== slot || wall <= fit.linear) return null
        return outcomeOf {
            val part = selected(slot, at) ?: return@outcomeOf null
            val move = OffsetMove({ if (it.name == slot.name) 0.0 else -wall }, fit, closing = true)
            val hollow = ShellChecks(wall, fit).hollow(part, listOf(slot), ShellSeams(move, fit), name)
            val cap = hollow.facesCalled(FaceName("$name.${slot.name.value}")).singleOrNull() ?: return@outcomeOf null
            val inner = mouth(hollow, cap) ?: return@outcomeOf null
            val carried = inner.side.name == FaceName("$name.${outer.side.name.value}") && move.surfaceOf(outer.side) == inner.side.surface
            val nested = hollow.shelledHeld.value.count == 1 && part.faces.size == hollow.faces.size
            val matches = carried && nested && inset(outer, inner)
            if (matches && clear(hollow, outer, inner)) join(slot, hollow, cap) else null
        }.orNull()
    }

    private fun nearSeam(slot: Face, point: Vec3): Boolean {
        val shells = body.shelledHeld.value
        return body.edgesMeeting(Aabb(point, point), fit.linear).any { edge ->
            val owner = body.facesOn(edge).distinct().singleOrNull()
            val seam = (owner?.surface as? BSplineSurface)?.seam
            val same = owner != null && shells.shellOf(owner) == shells.shellOf(slot)
            same && seam != null && !edge.isClosed && edge.midpoint.distanceTo(point) <= fit.linear
        }
    }

    private fun selected(slot: Face, at: List<Vec3>): Body? {
        if (at.none { nearSeam(slot, it) }) return null
        val shells = body.shelledHeld.value
        val part = if (shells.count == 1) body else Body(reachable(slot) { neighbours(it).toList() })
        val isolated = shells.count == 1 || body.facesMeeting(part.bounds, fit.linear).all { shells.shellOf(it) == shells.shellOf(slot) }
        return part.takeIf { isolated }
    }

    private class Mouth(val face: Face, val side: Face, val circle: Circle)

    private fun mouth(from: Body, cap: Face): Mouth? {
        val edge = cap.loops.singleOrNull()?.coedges?.singleOrNull()?.edge ?: return null
        val side = from.facesOn(edge).singleOrNull { it !== cap } ?: return null
        return (edge.curve as? Circle)?.takeIf { edge.isClosed && axial(cap, side, it) }?.let { Mouth(cap, side, it) }
    }

    private fun axial(cap: Face, side: Face, circle: Circle): Boolean {
        val plane = cap.surface as? Plane ?: return false
        val axis = when (val surface = side.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            else -> return false
        }
        return side.forward && (axis.z cross plane.frame.z).length <= fit.angular && axis.offAxis(circle.frame.origin) <= fit.linear
    }

    private fun inset(outer: Mouth, inner: Mouth): Boolean {
        val aligned = outer.face.surface == inner.face.surface && outer.face.forward == inner.face.forward
        val shift = outer.circle.frame.origin.distanceTo(inner.circle.frame.origin)
        return aligned && shift + inner.circle.radius < outer.circle.radius - fit.linear
    }

    // Nothing but the moved side may run into the disk the cap leaves open.
    private fun clear(hollow: Body, outer: Mouth, inner: Mouth): Boolean {
        val disk = outer.face.bounds
        return hollow.facesMeeting(disk, fit.linear).all { face ->
            face === inner.face || face === inner.side || clear(face, outer)
        }
    }

    private fun clear(face: Face, outer: Mouth): Boolean = when (val surface = face.surface) {
        is OffsetSurface -> {
            val margin = abs(surface.distance) + fit.linear
            surface.base.pieceTree.overlapping(outer.face.bounds, margin).all { i ->
                clear(surface.base.spans[i], outer.circle, margin)
            }
        }
        is Torus -> surface.major > surface.minor && outside(surface.signedDistance(outer.circle.frame.origin), outer.circle)
        is Cylinder, is Plane -> outside(surface.signedDistance(outer.circle.frame.origin), outer.circle)
        else -> false
    }

    private fun outside(distance: Double, disk: Circle) = abs(distance) > disk.radius + fit.linear

    // Every offset point lies within the offset distance of its base patch's hull.
    private fun clear(patch: SpanPatch, disk: Circle, margin: Double): Boolean {
        val box = patch.hull()
        val center = (box.min + box.max) * 0.5
        val reach = box.size.length / 2
        val axial = (center - disk.frame.origin) dot disk.frame.z
        val radial = maxOf(0.0, disk.frame.offAxis(center) - disk.radius)
        val gap = hypot(axial, radial)
        if (gap > reach + margin) return true
        if (gap + reach <= margin || reach <= fit.linear) return false
        val (u, v) = patch.netLengths()
        val splits = with(patch.span) {
            if (u > v) middleU > fromU && middleU < toU else middleV > fromV && middleV < toV
        }
        return splits && patch.halved(u > v).let { (a, b) -> clear(a, disk, margin) && clear(b, disk, margin) }
    }

    private fun join(slot: Face, hollow: Body, cap: Face): Body? {
        val rim = slot.withLoops(slot.loops + cap.loops.single().reversed())
        val inside = hollow.faces.filterNot { it === cap }.map { face ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)
        }
        val made = carriedBody(body, mapOf(slot to listOf(rim)), inside)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}
