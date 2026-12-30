package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.bending
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over

/**
 * One face offset by itself, every other face left on its surface. A fillet's face keeps the middle it is rolled round:
 * its radius changes by the distance, and a wall stands where it leaves a face it ran smoothly into. [Shells.moveFace]
 * rolls the fillet anew at the size the move asks instead, its sides running on to meet it.
 */
object FaceOffsets {
    fun offset(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        val picked = body.faceCalled(face) ?: fail(FailureKind.INVALID_INPUT, "the face $face to offset is not a face of the body")
        cornerRunOn(body, picked, distance, tolerance)?.let { return@outcomeOf it }
        val lone = Rounds.withSwept(body, tolerance).map { Round(it.face, it.sides, it.arc, it.rails, setOf(it.face)) }
        LeftoverStrips(body, lone, tolerance).joined(picked)?.let {
            val made = offset(it.body, it.fillet, distance, it.fit).orFail()
            return@outcomeOf made.takeIf { sound(made, body, tolerance) }
                ?: fail(FailureKind.INVALID_RESULT, "the fillet the face $face is a strip of is not sound where it is offset to")
        }
        val round = lone.firstOrNull { it.face == face }
        if (round == null) {
            return@outcomeOf ball(body, picked, distance, tolerance)
                ?: patch(body, picked, distance, tolerance)
                ?: strip(body, picked, distance, tolerance)
                ?: Shells.moveFace(body, face, distance, tolerance).orFail()
        }
        val radius = if (round.arc.convex) round.radius + distance else round.radius - distance
        if (radius <= tolerance.linear) return@outcomeOf takenOff(body, picked, round, lone, tolerance)
        if (passesAxis(picked, distance)) return@outcomeOf overgrown(body, picked, distance, lone, tolerance)
        runOn(body, picked, distance, tolerance)
    }

    private fun cornerRunOn(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? =
        outcomeOf { TubeRunOn(body, face, tolerance).moved(distance) }.orNull()
            ?.takeIf { alone(it, body, face, tolerance) && sound(it, body, tolerance) }

    /** The ball [face] where fillets meet offset by itself, gone where no radius is left; null where it is no such ball. */
    private fun ball(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? {
        val sphere = face.surface as? Sphere ?: return null
        val rim = face.edges.toList()
        val smooth = rim.all { smoothInto(body.facesOf, setOf(face), face, it) }
        val meetsFillets = smooth && body.facesBeside(face).none { it.surface is Plane }
        if (rim.isEmpty() || !meetsFillets) return null
        val at = rim.first().midpoint
        val convex = (at - sphere.frame.origin) dot face.normalAt(at) > 0.0
        val radius = if (convex) sphere.radius + distance else sphere.radius - distance
        if (radius > tolerance.linear) return stepped(body, face, distance, tolerance)
        return Heals.closedOver(body, setOf(face.name), tolerance)
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces round the fillet do not close where it was")
    }

    /** The torus [face], smooth to some faces beside it but no fillet between two, offset by itself on walls all round. */
    internal fun patch(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? {
        if (face.surface !is Torus || Rounds.roundOf(body, face.name, tolerance.over(body)) != null) return null
        if (!smoothSomewhere(body, face, tolerance)) return null
        val ways = listOf(
            { NormalSteps(body, face, tolerance, everyEdge = true).moved(distance) },
            { AxisSteps(body, face, tolerance).moved(distance) },
        )
        return ways.firstNotNullOfOrNull { way -> outcomeOf { way() }.orNull()?.takeIf { sound(it, body, tolerance) } }
    }

    /**
     * The free-form [face], smooth to some faces beside it but no fillet between two, offset by itself: a wall stands along
     * each edge it ran smoothly across, and the faces it met at an angle run on to it or are cut back. One that goes clean
     * through what it stands on leaves only the walls at its ends ([StrokePassed]).
     */
    private fun strip(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? {
        if (face.surface !is BSplineSurface || !smoothSomewhere(body, face, tolerance)) return null
        val through = outcomeOf { StrokePassed(body, face, tolerance).moved(distance) }.orNull()
        return through?.takeIf { sound(it, body, tolerance) } ?: outcomeOf { stepped(body, face, distance, tolerance) }.orNull()
    }

    private fun smoothSomewhere(body: Body, face: Face, tolerance: Tolerance): Boolean {
        val fit = tolerance.over(body)
        return face.edges.any { edge -> body.facesOn(edge).any { it !== face && smoothAlong(edge, face, it, fit) } }
    }

    /**
     * [face], which the offset takes past its own axis, gone: a face that touched it at a corner alone runs on over the
     * gap, or the ball of a fillet beside it rolls on over it.
     */
    private fun overgrown(body: Body, face: Face, distance: Double, lone: List<Round>, tolerance: Tolerance): Body =
        CornerClosing(body, face, tolerance).closed().firstOrNull {
            sound(it, body, tolerance) && MassProperties.taken(it, body, face.bounds) * distance > 0.0
        } ?: GapRolledOver(body, face, lone, tolerance).closed().firstOrNull { sound(it, body, tolerance) }
            ?: outcomeOf { AxisSteps(body, face, tolerance).moved(distance) }.orNull()?.takeIf { sound(it, body, tolerance) }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the face ${face.name} offset this far crosses itself")

    /** Whether a corner of [face], once offset, lies past a middle the face bends round there: it would cross itself. */
    private fun passesAxis(face: Face, distance: Double): Boolean {
        val out = if (face.forward) distance else -distance
        return face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.any { corner ->
            face.surface.bending(corner).let { minOf(out * it.sharpest, out * it.gentlest) } <= -1.0
        }
    }

    /** [body] without the fillet [round], the rest of its chain left where it lies. */
    private fun takenOff(body: Body, face: Face, round: Round, lone: List<Round>, tolerance: Tolerance): Body {
        val between = outcomeOf { LoneFillet(body, lone.associateBy { it.face }, tolerance).removed(face) }
        between.orNull()?.takeIf { sound(it, body, tolerance) }?.let { return it }
        val taken = outcomeOf { Rounds.takenOffAlone(body, listOf(round), lone, tolerance) }
        taken.orNull()?.takeIf { sound(it, body, tolerance) }?.let { return it }
        // Where the chain runs on into a face neither cut back nor run on to close there, a wall stands across it.
        val rounds = lone.associateBy { it.face }
        val made = listOf(setOf(0), setOf(1), setOf(0, 1)).firstNotNullOfOrNull { walled ->
            val off = outcomeOf { LoneFillet(body, rounds, tolerance, walled = walled).removed(face) }.orNull()
            off?.takeIf { sound(it, body, tolerance) }
        } ?: CarriedOver(body, face, tolerance).closed().firstOrNull { sound(it, body, tolerance) }
        if (made == null) taken.orFail()
        return made ?: fail(FailureKind.INVALID_RESULT, "the faces round the fillet do not close where it was")
    }

    /** [face] offset by itself, and run on past an end where only a face made up across the cut would close it. */
    private fun runOn(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body {
        val made = stepped(body, face, distance, tolerance)
        val through = outcomeOf {
            RadialSector(body, face, tolerance).run { if (distance < 0.0 && closedAcross(made)) runOn(distance) else null }
        }.orNull()
        return through?.takeIf { alone(it, body, face, tolerance) && sound(it, body, tolerance) } ?: made
    }

    private fun stepped(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body {
        val ways = listOf(
            { RadialStep(body, face, tolerance).moved(distance) },
            { NormalSteps(body, face, tolerance.meeting(body), tolerance).moved(distance) },
            { TurnedOffset(body, face, tolerance).moved(distance) },
            { RimSections(body, face, tolerance).moved(distance) },
            { RadialSector(body, face, tolerance).moved(distance) },
        )
        fun kept(way: () -> Body?): Body? =
            outcomeOf { way() }.orNull()?.takeIf { alone(it, body, face, tolerance) && sound(it, body, tolerance) }
        ways.firstNotNullOfOrNull(::kept)?.let { return it }
        val slab = kept { CurvedOffsetSlab.moved(body, face.name, distance, tolerance) }
        if (slab != null && standing(slab, body, face, tolerance)) return slab
        return kept { NormalSteps(body, face, tolerance.meeting(body), tolerance, everyEdge = true).moved(distance) }
            ?: slab
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces round the fillet do not meet it where it is offset to")
    }

    /**
     * Whether every face [made] has anew stands on the border [face] had. One clear of it is the underside of the slab
     * the offset was laid on as, left hanging where a face at its end falls away from it.
     */
    private fun standing(made: Body, body: Body, face: Face, tolerance: Tolerance): Boolean {
        val fit = tolerance.over(body).linear
        val was = body.faces.mapTo(LinkedHashSet()) { it.name }
        val border = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
        return made.faces.filter { now -> now.name !in was && now.origins.none { it in was } }.all { wall ->
            border.any { wall.surface.point(wall.surface.parameters(it)).distanceTo(it) <= fit }
        }
    }

    internal fun sound(made: Body, body: Body, tolerance: Tolerance): Boolean =
        BodyCheck.wholeSince(made, listOf(body), tolerance.meeting(body))

    /** Whether every face of [made] kept from [body] but [face] lies on the surface it had. */
    private fun alone(made: Body, body: Body, face: Face, tolerance: Tolerance): Boolean {
        val fit = tolerance.over(body)
        val was = body.faces.associateBy { it.name }
        return made.faces.all { now ->
            val before = was[now.name]?.takeIf { it.name != face.name && it.surface != now.surface } ?: return@all true
            val at = before.edges.firstOrNull()?.midpoint ?: return@all true
            now.surface.coincidesWith(before.surface, fit, at)
        }
    }
}

/** Ends a way of making the offset that the faces round the one offset do not let close. */
internal fun unmet(): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces round the one offset do not meet")
