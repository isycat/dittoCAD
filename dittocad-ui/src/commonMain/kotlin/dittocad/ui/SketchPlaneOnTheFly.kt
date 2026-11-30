package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.SketchPointId
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.plainStanding
/**
 * A construction plane made on the fly through points [through] of sketch [sketch], the first, second and third: at the
 * first, facing square to the ways to the other two, aimed at the second, each held by a link to the sketch's point so
 * it follows them (decision 6); what it is drawn on from then on. Null, saying why, for three points in one line.
 */
internal fun Session.planeOnTheFly(sketch: FeatureId, through: List<SketchPointId>): SpacePlane? {
    val at = pointsInModel(evaluation.sketches[sketch])
    val (a, b, c) = through.map { at[it] ?: return null }
    val normal = ((b - a) cross (c - a)).takeIf { it.length > Tolerance.DEFAULT.linear * (b - a).length }
        ?.normalized() ?: return null.also { view.announce(IN_ONE_LINE) }
    val places = through.map { Anchor.Sketched(active, sketch, it) }
    val ways = places.drop(1).map { Anchor.Between(active, listOf(places.first(), it)) }
    val tied = ties(places.first(), Anchor.Square(active, ways)).orEmpty() + Tie(listOf(HandleNames.AIMING), places[1])
    val geometry = DatumGeometry.Plane(Frame.fromZ(a, normal, (b - a).normalized()))
    val level = part.levelFor(ConstructionFeature(plainStanding(geometry, Transform.IDENTITY).datum), view.editing, evaluation)
    val standing = plainStanding(geometry, evaluation.frames[level] ?: Transform.IDENTITY)
    val made = add(PLANE_NAME, ConstructionFeature(standing.datum), select = false) { id ->
        TiedPlace(
            standing.location,
            standing.rotation,
            tied.map { SnapLink(SnappedHandle(active, HandleOwner.Feature(id), it.names), it.to, it.offset) },
        )
    }
    return SpacePlane(null, null, a, normal, made)
}

private const val PLANE_NAME = "Plane"

/** Said where three points picked for a plane lie in one line, which no one plane runs through. */
internal const val IN_ONE_LINE = "These three points lie in one line, so no one plane runs through them: pick another"
