package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.round

/** Nearby original edges inspected when checking a widened boss: work, counted and never timed. */
internal object WidenedBossWork {
    var edgeChecks = 0L
}

/**
 * A round boss's side pulled out: the side goes all the way round its axis, with a flat end square to the axis, and
 * stands at its other end on whatever the boss rises from. Widened, the boss is the solid of the side where it lands,
 * from that flat end down into what it stands on, joined to the body: the end runs on to the new side, and what it stands
 * on is met wherever the wider side reaches it.
 */
internal object WidenedBoss {
    /** [body] with [face] pulled out [distance] where it is such a boss's side; null elsewhere. */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        if (distance <= 0.0) return null
        val worked = tolerance.over(body)
        val boss = body.faceNamed(face)?.let { bossOf(body, it, worked) } ?: return null
        return boss.widened(body, distance, tolerance)?.takeIf { boss.fits(body, it, distance) }
    }

    /** [side] as a boss's side: all the way round its axis, one flat end square to the axis, the rest standing on others. */
    private fun bossOf(body: Body, side: Face, tolerance: Tolerance): Boss? {
        val axis = axisOf(side.surface) ?: return null
        // A side all the way round its axis is closed by a seam, or bounded by loops that each go round.
        val uses = side.loops.flatMap { it.coedges }.groupingBy { it.edge }.eachCount()
        val seams = uses.filterValues { it > 1 }.keys
        val round = seams.isNotEmpty() || (side.loops.size > 1 && side.loops.all { abs(winding(it, axis)) >= PI })
        val rims = side.edges.filter { it !in seams }.associateWith { edge -> body.facesOf[edge].orEmpty().filter { it !== side } }
        if (!round || rims.values.any { it.size != 1 }) return null
        // The flat end is the one the side bounds all round: the ground it stands on runs on past it.
        val cap = rims.values.flatten().distinct().singleOrNull { square(it, axis, tolerance) && it.edges.all { edge -> edge in rims } }
        val feet = rims.filterValues { it.single() !== cap }.keys.flatMap { samples(it, true) }.map { (it - axis.origin) dot axis.z }
        return cap?.takeIf { feet.isNotEmpty() }?.let { Boss(side, axis, it, feet, tolerance) }?.takeIf { it.standing }
    }

    private fun axisOf(surface: Surface): Frame? = when (surface) {
        is Cone -> surface.frame
        is Cylinder -> surface.frame
        else -> null
    }

    /** Whether [face] is flat and square to [axis]. */
    private fun square(face: Face, axis: Frame, tolerance: Tolerance): Boolean {
        val plane = face.surface as? Plane ?: return false
        return abs(abs(plane.frame.z dot axis.z) - 1.0) <= tolerance.angular
    }

    private class Boss(val side: Face, val axis: Frame, val cap: Face, val feet: List<Double>, val tolerance: Tolerance) {
        val top = height(cap.edges.first().midpoint)
        val up = top > feet.max()

        /** Whether the flat end lies wholly past where the side stands. */
        val standing = up || top < feet.min()
        private val footName = FaceName("${side.name.value}.boss.foot")

        fun height(p: Vec3): Double = (p - axis.origin) dot axis.z

        /** The body joined to the solid of the side where it lands, sunk as far into the ground as the ground drops. */
        fun widened(body: Body, distance: Double, exact: Tolerance): Body? {
            val landing = side.surface.offset(if (side.forward) distance else -distance)
            val at = axis.origin + axis.z * top
            // What the boss stands on drops away past its foot about as steeply as it does under the foot, and no further.
            val span = feet.max() - feet.min()
            val depth = span * (1.0 + distance / radiusOf(side.surface, axis.origin + axis.z * feet.min())) + distance
            val heights = if (up) feet.min() - depth to top else top to feet.max() + depth
            val tool = solidOf(landing, heights).takeIf { radiusOf(landing, at) > radiusOf(side.surface, at) } ?: return null
            val joined = Booleans.union(body, tool, exact).orNull() ?: return null
            return simplifyTouched(joined, body, tolerance)
        }

        /**
         * Whether [made] is the body with the side [distance] further out: every point it has that the body had not lies
         * between the side and where it went, the solid's foot is gone within the body, and it is sound.
         */
        fun fits(body: Body, made: Body, distance: Double): Boolean {
            val outward = if (side.forward) 1.0 else -1.0
            val reach = -tolerance.linear..distance + tolerance.linear
            val within = fresh(body, made, tolerance).all { outward * side.surface.signedDistance(it) in reach }
            return within && made.faceNamed(footName) == null && BodyCheck.soundSince(made, listOf(body), tolerance)
        }

        /** The solid that [landing] bounds about the axis between [heights], its side and end named as the face and its end. */
        private fun solidOf(landing: Surface, heights: Pair<Double, Double>): Body? {
            val (low, high) = heights
            val radius = { h: Double -> radiusOf(landing, axis.origin + axis.z * h) }
            if (radius(low) <= tolerance.linear || radius(high) <= tolerance.linear) return null
            val outline = listOf(Vec2(0.0, low), Vec2(radius(low), low), Vec2(radius(high), high), Vec2(0.0, high))
            val made = Solids.revolve(
                Profile.polygon(outline),
                Frame(axis.origin, axis.x, axis.z),
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                2.0 * PI,
                "${side.name.value}.boss",
                tolerance,
            ).orNull() ?: return null
            return Body(
                made.faces.map { face ->
                    when {
                        face.surface !is Plane -> Face(face.surface, face.forward, face.loops, side.name, side.origins)
                        abs(height(face.edges.first().midpoint) - top) <= tolerance.linear ->
                            Face(face.surface, face.forward, face.loops, cap.name, cap.origins)
                        else -> Face(face.surface, face.forward, face.loops, footName, face.origins)
                    }
                },
            )
        }
    }

    private fun radiusOf(surface: Surface, at: Vec3): Double = when (surface) {
        is Cone -> surface.radius + surface.slope * ((at - surface.frame.origin) dot surface.frame.z)
        is Cylinder -> surface.radius
        else -> 0.0
    }

    /** Corners and edge middles [made] holds that [body] did not. */
    internal fun fresh(body: Body, made: Body, tolerance: Tolerance): List<Vec3> {
        val margin = tolerance.linear
        val newFaces = made.facesSince(body)
        val newEdges = newFaces.flatMapTo(LinkedHashSet()) { it.edges }.filter { it !in body.facesOf }
        val newVerts = newEdges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            .filter { it !in body.facesAt }
        val freshCorners = newVerts.map { it.position }.filter { p -> noOldCornerNear(body, p, margin) }
        val freshMiddles = newEdges.map { it.midpoint }.filter { p -> noOldEdgeNear(body, p, margin) }
        return freshCorners + freshMiddles
    }

    private fun noOldCornerNear(body: Body, p: Vec3, margin: Double): Boolean =
        body.edgesMeeting(Aabb(p.x, p.y, p.z, p.x, p.y, p.z), margin).none { edge ->
            WidenedBossWork.edgeChecks++
            edge.startVertex.position.distanceTo(p) <= margin || edge.endVertex.position.distanceTo(p) <= margin
        }

    // An edge of the body cut short where the wider side meets it is no new edge: its middle moves along it.
    private fun noOldEdgeNear(body: Body, p: Vec3, margin: Double): Boolean =
        body.edgesMeeting(Aabb(p.x, p.y, p.z, p.x, p.y, p.z), margin).none { edge ->
            WidenedBossWork.edgeChecks++
            edge.midpoint.distanceTo(p) <= margin ||
                (edge.bounds.contains(p, margin) && edge.curve.point(edge.parameterOf(p)).distanceTo(p) <= margin)
        }

    private fun simplifyTouched(joined: Body, body: Body, tolerance: Tolerance): Body {
        val changed = joined.facesSince(body)
        if (changed.isEmpty()) return joined
        val seen = LinkedHashSet<Face>()
        changed.forEach { seed -> if (seed !in seen) seen.addAll(reachable(seed) { it.edges.flatMap(joined::facesOn) }) }
        val shell = seen.sortedWith(joined.inBodyOrder)
        val simplified = Simplifier(tolerance, untouched = shell.filterTo(LinkedHashSet(), body::holds)).run(shell)
        val kept = simplified.toCollection(LinkedHashSet())
        val removed = shell.filter { it !in kept }
        val added = simplified.filterNot(joined::holds)
        return if (removed.isEmpty() && added.isEmpty()) joined else carriedBody(joined, removed.associateWith { emptyList() }, added)
    }

    /** How far round [axis] [loop] turns in all. */
    private fun winding(loop: Loop, axis: Frame): Double {
        val angles = loop.coedges.flatMap { use -> samples(use.edge, use.forward) }.map { p ->
            val local = p - axis.origin
            atan2(local dot axis.y, local dot axis.x)
        }
        return (angles + angles.first()).zipWithNext { a, b ->
            val step = b - a
            step - 2.0 * PI * round(step / (2.0 * PI))
        }.sum()
    }

    /** Points along [edge] the way it is used, close enough that no step turns half way round an axis. */
    private fun samples(edge: Edge, forward: Boolean): List<Vec3> {
        val middle = (edge.start + edge.end) / 2.0
        val at = listOf(edge.start, (edge.start + middle) / 2.0, middle, (middle + edge.end) / 2.0)
        return (if (forward) at else at.map { edge.start + edge.end - it }).map(edge.curve::point)
    }
}
