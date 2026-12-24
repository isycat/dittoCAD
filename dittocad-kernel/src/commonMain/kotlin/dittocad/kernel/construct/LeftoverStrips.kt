package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

/** The strips a file leaves as B-spline faces between a fillet's end and the next, each a piece of the fillet whose surface it lies on. */
internal class LeftoverStrips(private val body: Body, fillets: List<Round>, private val tolerance: Tolerance) {
    private val fillets = fillets.associateBy { it.face }

    /** The [body] with a strip made one face with its [fillet], and the accuracy [fit] the file drew the strip to. */
    class Joined(val body: Body, val fillet: FaceName, val fit: Tolerance)

    /** [strip] and the fillet it is a piece of made one face, with that fillet's name; null where it is a piece of none. */
    fun joined(strip: Face): Joined? {
        val sheet = strip.surface as? BSplineSurface ?: return null
        val fit = fitOf(strip)
        val (end, fillet) = strip.edges.filter { smoothInto(body.facesOf, emptySet(), strip, it) && shorterThan(it, strip) }
            .mapNotNull { edge -> body.facesOn(edge).singleOrNull { it !== strip }?.let { edge to it } }
            .firstOrNull { (_, face) -> isPieceOf(face, strip) && sheet.liesOn(face.surface, fit, near = strip.bounds) } ?: return null
        val laid = Face(fillet.surface, fillet.forward, strip.loops, strip.name, strip.origins)
        val simplifier = Simplifier(fit)
        val whole = simplifier.mergedAs(listOf(fillet, laid), fillet.name, fillet.origins + strip.origins) ?: return null
        // The borders the fillet and the strip each shared with a side run on as one where they lie on one line.
        val corners = setOf(end.startVertex, end.endVertex)
        val beside = corners.flatMap { body.facesAt.getValue(it) }.distinct() - strip - fillet
        val changed = (beside + fillet).zip(simplifier.joinEdgesFrom(beside + whole, corners)) { was, now -> was to listOf(now) }
        return Joined(carriedBody(body, changed.toMap() + (strip to emptyList()), emptyList()), fillet.name, fit)
    }

    /** Whether [strip] reaches less far from the [end] it shares with the fillet than that end is long. */
    private fun shorterThan(end: Edge, strip: Face): Boolean = end.startVertex.position.distanceTo(end.endVertex.position).let {
        abs(strip.measure.area) < it * it
    }

    /** Whether [strip] lies past an end of the fillet [face], not along one of the sides it rounds. */
    private fun isPieceOf(face: Face, strip: Face): Boolean = face.surface !is BSplineSurface &&
        fillets[face.name]?.sides?.let { (one, other) -> strip.name !in one && strip.name !in other } == true

    /** The accuracy [strip] is drawn to: how far the file left its edges off it. */
    private fun fitOf(strip: Face): Tolerance {
        val stray = strip.strays.values.maxOrNull()?.takeIf { it <= LOOSEST_FIT } ?: 0.0
        return tolerance.copy(linear = maxOf(tolerance.linear, stray * FIT_MARGIN))
    }
}
