package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** A part dragged taken to where [joint] holds it to another part's face: every part's [placements] with it held. */
data class Snap(val joint: Joint, val placements: Map<PartId, Transform>)

/**
 * Joints inferred from geometry as a part is dragged: a face of the part come near a face of another part that it fits,
 * a flat face facing a flat face, a round face about another's axis or resting on a flat one, or a ball about another's
 * centre, takes the part
 * there, turned as little as it must be, and the joint that would hold it is what letting go offers.
 */
object Snapping {
    /**
     * Where [pull]'s part, dragged to where [document] places it now, snaps: to the nearest face of another part that one
     * of its faces fits within [reach] millimetres and a few degrees, the part then taken there as its joints and that
     * joint let it, every other part held where it is; null where no face fits near enough or the part cannot be taken
     * there. The joint is named when it is offered. What is looked at is narrowed by [scope], kept for the whole drag:
     * the parts in scope, the bodies near by their boxes, the faces near of the kinds that can fit ([SnapScope]); and each
     * fit tried is solved by [dragging], kept for the drag too, for the part's piece alone.
     */
    fun snapped(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        pull: Pull,
        reach: Double,
        originOf: (PartId, ElementId?) -> Vec3 = { _, _ -> Vec3.ZERO },
        scope: SnapScope = SnapScope(document, bodiesOf, pull.part),
        dragging: Dragging = Dragging(document, bodiesOf, parameters, pull.part, originOf),
    ): Snap? {
        val moving = pull.part
        val at = { part: PartId -> Joining.placementOf(document, part) }
        val placedMine = at(moving)
        val mine = bodiesOf(moving).toList().ifEmpty { return null }
        val box = mine.map { Interference.placedBox(it.bounds, placedMine) }.reduce { all, next -> all.union(next) }
        val near = scope.bodiesNear(document, box, reach, dragging.placedSoFar).ifEmpty { return null }
        val step = Step(scope, moving, placedMine, dragging::joined, reach)
        // The nearest first; where as near, in the order weighing every pair took them in: the part's own faces, then
        // the other parts', each in the order of the parts, their volumes and their faces.
        val fits = near.flatMap { other -> mine.withIndex().flatMap { (index, volume) -> step.fitsWith(index, volume, other) } }
            .sortedWith(BY_NEAREST)
            .map { Triple(it.that, it.one, it.fit) }
        return fits.take(TRIED).firstNotNullOfOrNull { (other, one, fit) ->
            val joint = Joint(UNNAMED, other.end, one.end, fit.first)
            val placed = dragging.step(document, pull, tried = joint) ?: return@firstNotNullOfOrNull null
            // As far from where it was dragged as the fit was, and as a point that far from the face moves as it turns.
            val lever = at(moving).point(pull.grabbed).distanceTo(one.middle) + one.extent
            val went = placed.getValue(moving).point(pull.grabbed).distanceTo(at(moving).point(pull.grabbed))
            Snap(joint, placed).takeIf { went <= fit.second + reach + lever * ANGLE_REACH }
        }
    }

    /**
     * One step of a drag of [moving], placed by [placedMine], looking within [reach] in [scope]; [joined] the faces
     * joints hold already. Each face is seen once a step, by its part: parts made alike share their bodies, placed apart.
     */
    private class Step(
        val scope: SnapScope,
        val moving: PartId,
        val placedMine: Transform,
        val joined: (PartFace) -> Boolean,
        val reach: Double,
    ) {
        private val seen = LinkedHashMap<Pair<PartId, Face>, Seen?>()

        private fun look(part: PartId, face: Face, at: Transform) = seen.getOrPut(part to face) { faceSeen(part, face, at) }

        /**
         * The fits of faces of [body], the [index]-th volume of the part dragged, with faces of [near]'s volume: of its own
         * faces only those that could come within reach of that volume, by kind; of that volume's only those of the
         * kinds each can fit, near enough for any fit with it.
         */
        @OptIn(RawPlacing::class)
        fun fitsWith(index: Int, volume: Volume, near: SnapScope.Near): List<Fit> {
            val (body, placed) = volume.solid to (volume.own?.let(placedMine::after) ?: placedMine)
            val theirs = scope.facesOf(near.body)
            val local = Interference.placedBox(Interference.placedBox(near.body.bounds, near.at), placed.inverse())
            return scope.facesOf(body).flatMap { (kind, own) ->
                val widest = kind.fits.maxOf { theirs[it]?.widest ?: 0.0 }
                own.tree.overlapping(local, 2.0 * (widest + reach)).flatMap { at ->
                    val one = look(moving, own.faces[at], placed) ?: return@flatMap emptyList()
                    val mine = Place(0, index, own.indices[at])
                    val inOther = Interference.placedBox(Interference.placedBox(one.face.bounds, placed), near.at.inverse())
                    kind.fits.mapNotNull(theirs::get).flatMap { faces ->
                        faces.tree.overlapping(inOther, 2.0 * (one.face.spread + reach)).mapNotNull { found ->
                            val that = look(near.part, faces.faces[found], near.at) ?: return@mapNotNull null
                            fit(one, that)?.let { Fit(that, one, it, mine, Place(near.partIndex, near.bodyIndex, faces.indices[found])) }
                        }
                    }
                }
            }
        }

        /** How [one] fits [that], weighed; null where both are joined already, too far apart, or not fitting. */
        private fun fit(one: Seen, that: Seen): Pair<JointKind, Double>? {
            if (joined(that.end) && joined(one.end)) return null
            pairsWeighed++
            if (that.middle.distanceTo(one.middle) > 2.0 * (one.spread + that.spread + reach)) return null
            return fitOf(one, that, reach)
        }
    }

    /** Where a face stood in the order every pair was weighed in: the [face]-th of the [body]-th volume of the [part]-th part. */
    private data class Place(val part: Int, val body: Int, val face: Int)

    /** A fit of [one], the part's, at [mine], with [that], at [theirs]. */
    private class Fit(val that: Seen, val one: Seen, val fit: Pair<JointKind, Double>, val mine: Place, val theirs: Place)

    private val IN_ORDER = compareBy<Place>({ it.part }, { it.body }, { it.face })

    // The nearest first; where as near, the first weighed.
    private val BY_NEAREST = compareBy<Fit> { it.fit.second }.thenBy(IN_ORDER) { it.mine }.thenBy(IN_ORDER) { it.theirs }

    /** How many pairs of faces were weighed for a fit, and how many faces were looked at, all told: what snapping cost, for tests. */
    var pairsWeighed: Long = 0
        private set
    var facesSeen: Long = 0
        private set

    /** A face of [part] where [at] places it: its end as a joint names it, its surface placed, its middle and how far it reaches. */
    private class Seen(val end: PartFace, val face: Face, val surface: Surface, val middle: Vec3, val extent: Double) {
        /** How far from its middle what a fit measures of it may lie: its points, and a round face's axis or centre too. */
        val spread: Double = extent + when (surface) {
            is Cylinder -> surface.radius
            is Sphere -> surface.radius
            else -> 0.0
        }
    }

    /** [face] of [part] as a joint can snap to it, placed by [at]: flat, round and ball faces; null for any other. */
    private fun faceSeen(part: PartId, face: Face, at: Transform): Seen? {
        if (face.surface !is Plane && face.surface !is Cylinder && face.surface !is Sphere) return null
        facesSeen++
        // A whole face, a ball's, has no corner: its box's middle and corners stand for it.
        val points = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.ifEmpty { face.bounds.corners }
        val middle = points.reduce { all, next -> all + next } * (1.0 / points.size)
        val extent = points.maxOf { it.distanceTo(middle) }
        return Seen(PartFace(part, FaceReference(face.name.value)), face, face.surface.transformed(at), at.point(middle), extent)
    }

    /** How [one], of the part dragged, fits [other] within [reach], and how far it is from fitting; null where it does not. */
    private fun fitOf(one: Seen, other: Seen, reach: Double): Pair<JointKind, Double>? {
        val (a, b) = one.surface to other.surface
        return when {
            a is Plane && b is Plane -> facing(one, a, other, b, reach)
            a is Cylinder && b is Cylinder -> onAxis(one, a, other, b, reach)
            a is Sphere && b is Sphere -> {
                val off = a.frame.origin.distanceTo(b.frame.origin)
                (JointKind.BALL to off).takeIf { off <= maxOf(reach, minOf(a.radius, b.radius)) }
            }
            a is Cylinder && b is Plane -> resting(one, a, other, b, reach)
            a is Plane && b is Cylinder -> resting(other, b, one, a, reach)
            else -> null
        }
    }

    /** How flat face [one], its surface [a], faces flat face [other], its surface [b], within [reach]; null where it does not. */
    private fun facing(one: Seen, a: Plane, other: Seen, b: Plane, reach: Double): Pair<JointKind, Double>? {
        val facing = (a.frame.z dot b.frame.z) * (if (one.face.forward == other.face.forward) 1.0 else -1.0)
        val gap = abs(b.signedDistance(one.middle))
        val apart = one.middle - other.middle
        val across = (apart - b.frame.z * (apart dot b.frame.z)).length
        return (JointKind.MATE to gap + (1.0 + facing) * one.extent)
            .takeIf { facing <= -ALIGNED && gap <= reach && across <= one.extent + other.extent }
    }

    /** How round face [one], its surface [a], lies about round face [other]'s axis, [b]'s, within [reach]; null where it does not. */
    private fun onAxis(one: Seen, a: Cylinder, other: Seen, b: Cylinder, reach: Double): Pair<JointKind, Double>? {
        val along = abs(a.frame.z dot b.frame.z)
        val onAxis = a.frame.origin + a.frame.z * ((one.middle - a.frame.origin) dot a.frame.z)
        val off = (onAxis - b.frame.origin).let { it - b.frame.z * (it dot b.frame.z) }.length
        val apart = abs((one.middle - other.middle) dot b.frame.z)
        return (JointKind.CONCENTRIC to off + (1.0 - along) * one.extent).takeIf {
            along >= ALIGNED && off <= maxOf(reach, minOf(a.radius, b.radius)) && apart <= one.extent + other.extent + reach
        }
    }

    /**
     * How round face [round], its surface [cylinder], rests on flat face [flat], its surface [plane], within [reach], and
     * how far it is from resting: its axis along the face within a few degrees, as far out in front of it as its radius,
     * over it; null where it does not. Measured by the round face's middle, the part dragged's either way.
     */
    private fun resting(round: Seen, cylinder: Cylinder, flat: Seen, plane: Plane, reach: Double): Pair<JointKind, Double>? {
        val outward = if (flat.face.forward) plane.frame.z else -plane.frame.z
        val across = abs(cylinder.frame.z dot outward)
        val onAxis = cylinder.frame.origin + cylinder.frame.z * ((round.middle - cylinder.frame.origin) dot cylinder.frame.z)
        val out = (onAxis - plane.frame.origin) dot outward
        val apart = round.middle - flat.middle
        val aside = (apart - outward * (apart dot outward)).length
        val gap = abs(out - cylinder.radius)
        return (JointKind.TANGENT to gap + across * round.extent)
            .takeIf { across <= LEANING && out > 0.0 && gap <= reach && aside <= round.extent + flat.extent }
    }

    // Faces within this many degrees of fitting are turned to fit; a part dragged is turned no further than that.
    private const val SNAP_DEGREES = 15.0
    private val ALIGNED = cos(SNAP_DEGREES * PI / 180.0)

    // How far from lying along a face, as the sine of the angle, a round face's axis may be to rest on it.
    private val LEANING = kotlin.math.sin(SNAP_DEGREES * PI / 180.0)

    // How far a point of a face this far from its middle moves as the face turns the most a snap turns it.
    private val ANGLE_REACH = 2.0 * kotlin.math.sin(SNAP_DEGREES * PI / 360.0)

    private const val UNNAMED = "Joint"

    // The nearest fits tried, each a solve, before the part is left where it was dragged.
    private const val TRIED = 3
}
