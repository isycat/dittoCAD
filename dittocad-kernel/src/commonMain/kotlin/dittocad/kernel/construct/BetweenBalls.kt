package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs

// Follow both ends of a roll through bends and mitres. A three-way ball or a spline cut ends the strip.
internal class BetweenBalls(
    private val body: Body,
    private val tolerance: Tolerance,
    private val incident: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = tolerance.over(body)

    fun remove(picked: FaceName): Body? {
        val strip = trace(picked) ?: return removeChain(picked)
        val run = FilletRun(body, tolerance, incident)
        return when {
            strip.spline != null -> run.removed(strip.rolls)
            // The ring can cross the crest twice. Keep the arc up to the first contact.
            endsOnRing(strip) -> run.removed(strip.rolls) ?: collapsed(strip)
            else -> collapsed(strip) ?: run.removed(strip.rolls)
        }
    }

    fun removeNamedAtRing(picked: Set<FaceName>): Body? {
        if (picked.size < 2) return null
        val strip = trace(picked.first(), picked) ?: return null
        if (strip.spline != null || strip.rolls.size != picked.size) return null
        return if (endsOnRing(strip)) FilletRun(body, tolerance, incident).removed(strip.rolls) else null
    }

    private fun endsOnRing(strip: Strip): Boolean = strip.balls.any { ball ->
        ball.edges.any { edge -> incident(edge).any { it.surface is Torus && it.name !in strip.faces } }
    }

    private fun collapsed(strip: Strip): Body? {
        val made = outcomeOf { Resurfacing(body, Unrounding(strip.faces, strip.rails), tolerance).result() }.orNull()
        return made?.takeIf { strip.faces.none { name -> it.faceNamed(name) != null } && BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun removeChain(picked: FaceName): Body? {
        val seed = Rounds.roundOf(body, picked, tolerance) ?: return null
        if (picked !in seed.chain) return null
        val chain = seed.chain.map { name -> Rounds.roundOf(body, name, tolerance) ?: return null }
        return FilletRun(body, tolerance, incident).removed(chain)
    }

    class Strip(val faces: Set<FaceName>, val rolls: List<Round>, val spline: Face?, val balls: Set<Face>) {
        val rails = rolls.flatMap { it.rails }.toSet()
    }

    fun trace(picked: FaceName, only: Set<FaceName>? = null): Strip? {
        val seed = Rounds.roundOf(body, picked, tolerance) ?: return null
        val start = body.faceNamed(picked) ?: return null
        return trace(start, seed, only)
    }

    private fun trace(start: Face, seed: Round, only: Set<FaceName>?): Strip? {
        val rolls = mutableListOf<Round>()
        val splines = linkedSetOf<Face>()
        val faces = linkedSetOf<FaceName>()
        val balls = linkedSetOf<Face>()
        val pending = ArrayDeque<Face>()
        pending.add(start)
        while (pending.isNotEmpty()) {
            val face = pending.removeFirst()
            if (face.surface is BSplineSurface) {
                splines.add(face)
                continue
            }
            if (!faces.add(face.name)) continue
            val ball = face.surface as? Sphere
            if (ball != null) {
                if (!cap(face, ball, seed)) return null
                balls.add(face)
            } else {
                val piece = piece(face, seed, only) ?: return null
                rolls.add(piece.roll)
                pending.addAll(piece.ends)
            }
        }
        return Strip(faces, rolls, splines.singleOrNull(), balls).takeIf {
            balls.isNotEmpty() && balls.size + splines.size == 2 && rolls.size > 1
        }
    }

    private class Piece(val roll: Round, val ends: List<Face>)

    private fun piece(face: Face, seed: Round, only: Set<FaceName>?): Piece? {
        if (only != null && face.name !in only) return null
        val roll = roll(face, seed) ?: return null
        val ends = face.edges.filterNot { it in roll.rails }
        if (ends.size != 2) return null
        val adjacent = ends.mapNotNull { edge ->
            val other = incident(edge).singleOrNull { it !== face } ?: return@mapNotNull null
            val follows = edge.curve is Circle && smoothAlong(edge, face, other, fit)
            other.takeIf { other.surface is BSplineSurface || follows || mitre(face, roll, edge, other, seed) }
        }
        return Piece(roll, adjacent).takeIf { adjacent.size == ends.size }
    }

    private val triangleSides = 3

    private fun cap(face: Face, ball: Sphere, seed: Round): Boolean =
        face.forward == seed.arc.convex && abs(ball.radius - seed.radius) <= fit.linear && face.edges.size == triangleSides &&
            face.edges.all { it.curve is Circle }

    private fun roll(face: Face, seed: Round): Round? {
        if ((face.surface !is Cylinder && face.surface !is Torus) || face.loops.size != 1) return null
        val roll = Rounds.roundOf(body, face.name, tolerance) ?: return null
        return roll.takeIf { it.arc.convex == seed.arc.convex && abs(it.radius - seed.radius) <= fit.linear && it.rails.size == 2 }
    }

    private fun mitre(face: Face, here: Round, edge: Edge, neighbour: Face, seed: Round): Boolean {
        if (edge.curve !is Ellipse || face.surface !is Cylinder || neighbour.surface !is Cylinder) return false
        val other = roll(neighbour, seed) ?: return false
        val sides = here.sides.first + here.sides.second
        return edge !in other.rails && (other.sides.first + other.sides.second).any(sides::contains)
    }
}
