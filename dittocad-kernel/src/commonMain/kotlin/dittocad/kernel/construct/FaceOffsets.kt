package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
        val lone = Rounds.withSwept(body, tolerance).map { Round(it.face, it.sides, it.arc, it.rails, setOf(it.face)) }
        val round = lone.firstOrNull { it.face == face } ?: return@outcomeOf Shells.moveFace(body, face, distance, tolerance).orFail()
        val radius = if (round.arc.convex) round.radius + distance else round.radius - distance
        if (radius <= tolerance.linear) return@outcomeOf takenOff(body, picked, round, lone, tolerance)
        if (passesAxis(picked, distance)) fail(FailureKind.UNSUPPORTED_GEOMETRY, "the face $face offset this far crosses itself")
        stepped(body, picked, distance, tolerance)
    }

    /** Whether a corner of the torus [face] lies past its axis once offset: offset so far, the face would cross itself. */
    private fun passesAxis(face: Face, distance: Double): Boolean {
        val torus = face.surface as? Torus ?: return false
        return face.edges.any { edge ->
            val point = edge.startVertex.position
            val out = (point - torus.frame.origin).let { it - torus.frame.z * (it dot torus.frame.z) }
            (out + face.normalAt(point) * distance) dot out <= 0.0
        }
    }

    /** [body] without the fillet [round], the rest of its chain left where it lies. */
    private fun takenOff(body: Body, face: Face, round: Round, lone: List<Round>, tolerance: Tolerance): Body {
        val between = outcomeOf { LoneFillet(body, lone.associateBy { it.face }, tolerance).removed(face) }
        between.orNull()?.takeIf { sound(it, body, tolerance) }?.let { return it }
        return Rounds.takenOffAlone(body, round, lone, tolerance).also { made ->
            if (!sound(made, body, tolerance)) fail(FailureKind.INVALID_RESULT, "the faces round the fillet do not close where it was")
        }
    }

    private fun stepped(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body {
        val ways = listOf(
            { RadialStep(body, face, tolerance).moved(distance) },
            { NormalSteps(body, face, tolerance.meeting(body)).moved(distance) },
            { TurnedOffset(body, face, tolerance).moved(distance) },
            { RimSections(body, face, tolerance).moved(distance) },
            { CurvedOffsetSlab.moved(body, face.name, distance, tolerance) },
        )
        return ways.firstNotNullOfOrNull { way ->
            outcomeOf { way() }.orNull()?.takeIf { alone(it, body, face, tolerance) && sound(it, body, tolerance) }
        } ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces round the fillet do not meet it where it is offset to")
    }

    private fun sound(made: Body, body: Body, tolerance: Tolerance): Boolean =
        BodyCheck.findingsSince(made, listOf(body), tolerance.meeting(body)).isEmpty()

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
