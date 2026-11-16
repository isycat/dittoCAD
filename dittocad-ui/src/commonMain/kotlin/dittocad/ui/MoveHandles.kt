package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
import dittocad.model.document.Element
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.InstanceFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.MoveFeature
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature

/**
 * The move handle at [feature]'s origin, with [parameters], placed from where its scope stands, [scope]: an arrow along
 * each of the model's X, Y and Z that moves what it places ([moveHandleOf]). None where the feature has no origin of its
 * own ([originOf]).
 */
fun originHandlesOf(feature: Feature, parameters: Map<String, Quantity>, scope: Vec3 = Vec3.ZERO): List<Handle> =
    originOf(feature.definition)?.let { written ->
        val from = pivotOf(feature.definition, parameters)?.let { scope + it } ?: return emptyList()
        moveHandleOf(written, parameters, from, movingAxesOf(feature.definition)) { Target.Origin(it) }
    }.orEmpty()

/**
 * Where [definition]'s origin is measured from in its scope: a move's pivot, which its handle stands on before it
 * carries it; nothing for anything else, whose origin is where it stands. Null where a coordinate is no length.
 */
private fun pivotOf(definition: FeatureDefinition, parameters: Map<String, Quantity>): Vec3? =
    (definition as? MoveFeature)?.pivot?.map { lengthOf(it, parameters) ?: return null }?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3.ZERO

/** The move handle of [element], its origin [written] from where what holds it stands, [scope]. */
fun elementHandlesOf(element: Element, parameters: Map<String, Quantity>, scope: Vec3): List<Handle> =
    moveHandleOf(element.origin, parameters, scope) { Target.ElementOrigin(element.id, it) }

/** The move handle of [part], at its origin among the document's parts. */
fun partHandlesOf(part: Part, parameters: Map<String, Quantity>): List<Handle> =
    moveHandleOf(part.origin, parameters, Vec3.ZERO) { Target.PartOrigin(part.id, it) }

/**
 * The move handle of an origin [written] as three lengths with [parameters], from [scope]: an arrow along each of the
 * model's [axes], each setting that coordinate, [target] says of what, a position that may go to nothing or below, as
 * it is dragged. One shared way for every origin: a feature's, a code volume's, an element's, a part's. None where a
 * coordinate does not evaluate to a length; an arrow whose coordinate a formula gives does not drag.
 */
fun moveHandleOf(
    written: List<String>,
    parameters: Map<String, Quantity>,
    scope: Vec3,
    axes: List<Int> = (0 until AXIS_COUNT).toList(),
    target: (Int) -> Target,
): List<Handle> {
    val values = written.map { lengthOf(it, parameters) ?: return emptyList() }
    val at = scope + Vec3(values[0], values[1], values[2])
    val directions = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    return axes.map { axis ->
        val term = termOf(target(axis), written[axis], parameters, 1.0)
        val moves = term?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
        Handle(HandleName.ORIGIN[axis], at, directions[axis], values[axis], moves, free = true, gizmoAxis = axis)
    }
}

/**
 * The axes along which moving [definition]'s origin moves what it places, as moving it along itself moves nothing: a
 * plane, a construction plane, a draft's neutral plane or a principal plane a mirror or a cut names, only along its
 * normal; a line, or the axis a pattern turns about, only square to it; a ray, whose start moves, a point, and anything
 * else, along all three.
 */
private fun movingAxesOf(definition: FeatureDefinition): List<Int> {
    val all = (0 until AXIS_COUNT).toList()
    return when (definition) {
        is ConstructionFeature -> when (val datum = definition.datum) {
            is Datum.Plane -> listOf(normalAxisOf(datum.plane))
            is Datum.Line -> all.filter { it != datum.axis.ordinal || datum.runs != Direction.BOTH }
            else -> all
        }
        is DraftFeature -> listOf(normalAxisOf(definition.plane))
        is MirrorFeature -> (definition.plane as? PlaneReference.Principal)?.let { listOf(normalAxisOf(it.plane)) } ?: all
        is PlaneCutFeature -> (definition.plane as? PlaneReference.Principal)?.let { listOf(normalAxisOf(it.plane)) } ?: all
        is PatternFeature -> (definition.placement as? Placement.Around)?.let { around ->
            all.filter { it != around.axis.ordinal }
        }
            ?: all
        else -> all
    }
}

/** The model's axis square to [plane]. */
private fun normalAxisOf(plane: dittocad.model.document.SketchPlane): Int = when (plane) {
    SketchPlane.XY -> 2
    SketchPlane.XZ -> 1
    SketchPlane.YZ -> 0
}

/**
 * The move handle of a construction plane through three points, [feature], lying as [placed] says: one arrow along the
 * plane's own normal, whichever way it faces, standing at [at], moving all three points along it together; none where
 * a formula gives one of their coordinates.
 */
fun normalHandleOf(feature: Feature, parameters: Map<String, Quantity>, placed: Frame, at: Vec3): List<Handle> {
    val points = ((feature.definition as? ConstructionFeature)?.datum as? Datum.ThroughPoints)?.points ?: return emptyList()
    val normal = placed.z
    val terms = points.flatMapIndexed { index, point ->
        point.mapIndexed { axis, written -> termOf(Target.Point(index, axis), written, parameters, normal.axis(axis)) }
    }
    val moves = if (terms.any { it == null }) Moves.Not(FORMULA) else Moves.Numbers(terms.filterNotNull())
    return listOf(Handle(HandleName.ALONG_NORMAL, at, normal, at dot normal, moves, free = true, gizmoAxis = ALONG_ITS_NORMAL))
}

/**
 * The origin [definition] is placed by, its coordinates as written, where it has one of its own: an extrusion of a
 * rectangle or a circle, a sketch placed by its own origin, a construction plane or line, a script, its own zero. A
 * sketched extrusion starts on its sketch, an extrusion of a face on the face, a sketch on a face or a plane on that,
 * and a press or pull has none.
 */
fun originOf(definition: FeatureDefinition): List<String>? = when (definition) {
    is ExtrudeFeature -> definition.origin.takeIf {
        definition.profile is ProfileDefinition.Rectangle || definition.profile is ProfileDefinition.Circle
    }
    is SketchFeature -> definition.sketch.origin.takeIf { definition.sketch.face == null && definition.sketch.on == null }
    // A plane through three points moves by all three, and one on a face by its point in the face's axes: neither has one
    // origin in the world to move.
    is ConstructionFeature -> definition.datum.takeIf {
        it !is Datum.ThroughPoints && it !is Datum.OnFace && it !is Datum.Fixed
    }?.origin
    // A script's volumes stand at its origin, the script's own zero; an imported solid where its file puts it, moved by its origin.
    is CodeFeature -> definition.origin
    is ImportedFeature -> definition.origin
    // An instance stands moved by its origin from where its element stands.
    is InstanceFeature -> definition.origin
    // A draft's neutral plane, a pattern's centre, a principal plane a mirror or a cut names: each stands at its origin.
    is DraftFeature -> definition.origin
    is PatternFeature -> (definition.placement as? Placement.Around)?.origin
    is MirrorFeature -> (definition.plane as? PlaneReference.Principal)?.origin
    is PlaneCutFeature -> (definition.plane as? PlaneReference.Principal)?.origin
    // A move's handle carries what it moves, from its pivot.
    is MoveFeature -> definition.by
    is FaceMoveFeature, is FaceTurnFeature, is FaceConstraintFeature, is BlendFeature, is RevolveFeature, is ShellFeature,
    is SweepFeature, is FaceDeleteFeature,
    -> null
}
