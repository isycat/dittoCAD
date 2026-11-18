package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.levelFor
import kotlin.math.atan2

/**
 * The document as the drag began, flat [target] face tilted about its line by [expression], an angle more. However
 * often a face is turned, it holds one turn, the one line its first plane and its last meet on, and that turn is folded into what made the face,
 * made as it is made, with no element of its own ("it should not show up on our hierarchy"). Only a face that cannot be
 * found as one feature makes it, as a face split by a cut after it, is turned by a Turn of its own. A turn back to
 * where it began leaves none.
 */
internal fun Session.faceSpun(target: Target.FaceSpin, expression: String): Document {
    val turn = quantityOf(expression, evaluation.parameters.inScope, Dimension.ANGLE)?.value ?: return gestureFrom
    val start = gestureFrom
    val held = start.partsById[active] ?: return start
    // Turns are written where what they turn is made, in its element's own coordinates, so they go wherever that
    // element or volume is moved after (owner report 653); carried from there to where it stands now.
    val motion = ownMotionOf(BodyId(target.body).creator)
    val maker = featuresIn(target.face).singleOrNull()?.let(held::featureOrNull)
        ?.takeIf { motion != null && it.link == null && it.definition !is FaceTurnFeature && ownMotionOf(it.id) != null }
    val turns = turnsOf(held, target.face, maker)
    val apartIn = held.features.firstOrNull { it.isTurnOf(target.face) }?.element ?: held.levelFor(
        FaceTurnFeature(target.face, TurnAxis.Fixed(listOf(0.0, 0.0, 0.0), listOf(0.0, 0.0, 1.0)), "0 deg"),
        view.editing,
        evaluation,
    )
    val carry = maker?.let { placeOf(Mover.Volume(it.id)) } ?: Locating.frameOf(held, apartIn, evaluation.parameters.inScope)
    // Where the face lay before any of them: each taken back, the last first.
    val first = turns.reversed().fold(PlaneAt(target.at, target.normal)) { plane, (line, angle) ->
        plane.turned(Line(carry.point(line.origin), carry.direction(line.direction)), -angle)
    }
    val last = PlaneAt(target.at, target.normal).turned(target.about, turn)
    val one = first.turnTo(last)?.let { (line, angle) ->
        val back = carry.inverse()
        FaceTurnFeature(
            target.face,
            TurnAxis.Fixed(back.point(line.origin).list(), back.direction(line.direction).list()),
            Units.written.angle(angle),
        )
    }
    val apart = held.features.filter { it.isTurnOf(target.face) }.map { it.id }.toSet()
    val next = if (maker != null) {
        held.copy(features = held.features.filter { it.id !in apart }).updating(maker.id) { made ->
            made.copy(faceTurns = made.faceTurns.filter { it.face != target.face } + listOfNotNull(one))
        }
    } else {
        apartTurned(held, apart, one, apartIn)
    }
    return start.updatingPart(active) { next }
}

/** [held] with the Turns of the face in [apart] made [one], the first kept and the rest gone; none where [one] is none. */
private fun Session.apartTurned(held: Part, apart: Set<FeatureId>, one: FaceTurnFeature?, level: ElementId?): Part {
    val kept = held.features.firstOrNull { it.id in apart }
    val rest = held.copy(features = held.features.filter { it.id !in apart || it.id == kept?.id })
    return when {
        one == null -> rest.copy(features = rest.features.filter { it.id != kept?.id })
        kept != null -> rest.updating(kept.id) { it.copy(definition = one) }
        else -> rest.adding(
            freeName(
                TURN_BASE,
                rest.features.map {
                    it.name
                },
            ),
            one,
            element = level,
        ).first
    }
}

/** Whether this is a Turn of [face] alone, about a line fixed in numbers, as dragging a face's rings makes. */
private fun Feature.isTurnOf(face: FaceReference): Boolean =
    !suppressed && (definition as? FaceTurnFeature)?.let { it.face == face && it.about is TurnAxis.Fixed && it.body == null } == true

/** The turns [face] is given, in the order they are made: the one folded into [maker], then any Turns of it. */
private fun Session.turnsOf(held: Part, face: FaceReference, maker: Feature?): List<Pair<Line, Double>> {
    val folded = maker?.faceTurns.orEmpty().filter { it.face == face }
    val apart = held.features.filter { it.isTurnOf(face) }.map { it.definition as FaceTurnFeature }
    return (folded + apart).mapNotNull { turned ->
        val about = turned.about as TurnAxis.Fixed
        val angle = quantityOf(turned.angle, evaluation.parameters.inScope, Dimension.ANGLE)?.value ?: return@mapNotNull null
        Line(about.origin.vector(), about.direction.vector()) to angle
    }
}

/** A plane through [at], facing [normal]. */
private data class PlaneAt(val at: Vec3, val normal: Vec3) {
    fun turned(about: Line, angle: Double): PlaneAt = Transform.rotation(about.direction, angle, about.origin).let {
        PlaneAt(it.point(at), it.direction(normal).normalized())
    }

    /** The line this and [other] meet on and the angle about it that turns this onto [other]; none where they are parallel. */
    fun turnTo(other: PlaneAt): Pair<Line, Double>? {
        val (n0, n1) = normal.normalized() to other.normal.normalized()
        val across = n0 cross n1
        val sine = across.length
        if (sine <= PARALLEL) return null
        val (c0, c1) = (n0 dot at) to (n1 dot other.at)
        val cosine = n0 dot n1
        val point = (n0 * (c0 - c1 * cosine) + n1 * (c1 - c0 * cosine)) * (1.0 / (sine * sine))
        return Line(point, across * (1.0 / sine)) to atan2(sine, cosine)
    }
}

private fun Vec3.list() = listOf(x, y, z)

private fun List<Double>.vector() = Vec3(this[0], this[1], this[2])

// Planes this near parallel are the same plane turned by nothing.
private const val PARALLEL = 1e-12
