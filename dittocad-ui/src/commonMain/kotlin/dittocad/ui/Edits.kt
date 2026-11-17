package dittocad.ui

import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SolidShape
import dittocad.model.document.SweepFeature
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.model.document.sphere
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.made
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey

/**
 * [feature] set to act on [body], or not, whatever stands there: one kept out is let in again, or one its tool volume
 * only touches let in by an include; one let in by an include is let go, or one it meets kept out by an exclude.
 */
fun Session.setActsOn(feature: FeatureId, body: BodyId, on: Boolean) = update(feature) { current ->
    val scope = current.definition.targets ?: return@update current
    val set = when {
        on && body in scope.exclude -> scope.copy(exclude = scope.exclude - body)
        on -> scope.copy(include = scope.include + body)
        body in scope.include -> scope.copy(include = scope.include - body)
        else -> scope.copy(exclude = scope.exclude + body)
    }
    current.copy(definition = current.definition.withTargets(set))
}

/** [document] with what [changes] set, of [feature] or of no feature, as [dragTo] sets them. */
internal fun Session.dragged(document: Document, feature: FeatureId?, changes: List<Change>): Document =
    changes.fold(document) { document, step ->
        when (val target = step.number) {
            is Target.PartOrigin -> document.updatingPart(target.part) { it.copy(origin = it.origin.setting(target.axis, step.expression)) }
            else -> document.updatingPart(active) { next -> withChange(next, feature, target, step.expression) }
        }
    }

private fun List<String>.setting(axis: Int, expression: String) = mapIndexed { index, written ->
    if (index ==
        axis
    ) {
        expression
    } else {
        written
    }
}

/** [part] with what [target] names, of [feature] where it is a feature's number, set to [expression]. */
private fun Session.withChange(part: Part, feature: FeatureId?, target: Target, expression: String): Part = when (target) {
    is Target.Parameter -> part.withParameter(target.name, expression)
    is Target.ElementOrigin -> part.copy(
        elements = part.elements.map { if (it.id == target.element) it.copy(origin = it.origin.setting(target.axis, expression)) else it },
    )
    is Target.PartOrigin -> part.copy(origin = part.origin.setting(target.axis, expression))
    // The first step of a drag adds the face move, the next ones change it; it goes where the face's maker is.
    is Target.FaceMove -> part.faceMoving(target.face, target.body)?.let { moving ->
        part.updating(moving) { it.made((it.definition as FaceMoveFeature).copy(distance = expression)) }
    }
        ?: part.pressingOrPulling(
            target.face,
            expression,
            part.features.firstOrNull {
                it.id == makerOf(target.face)
            }?.element,
            target.body,
        ).first
    is Target.Control -> part.updating(checkNotNull(feature)) { current ->
        val code = current.definition as CodeFeature
        val written = ControlValue.parse(expression)?.let { scripts.withControl(code.source, target.id, it).valueOrNull() }
        current.copy(definition = code.copy(source = written ?: code.source))
    }
    is Target.Carry, is Target.Turn, is Target.TurnBy, is Target.Grow, is Target.Pivot -> placedAlike(checkNotNull(feature)).fold(part) {
            next,
            maker,
        ->
        next.updating(maker) { current ->
            current.copy(placement = (current.placement ?: VolumePlacement()).withNumber(target, expression))
        }
    }
    is Target.Of -> part.updating(target.feature) { current -> current.made(current.definition.withNumber(target.inner, expression)) }
    else -> part.updating(checkNotNull(feature)) { current -> current.made(current.definition.withNumber(target, expression)) }
}

/** The features whose placements are set as [feature]'s is: all the move tool moves, where it moves [feature]'s volumes. */
private fun Session.placedAlike(feature: FeatureId): List<FeatureId> = view.tool?.makers?.takeIf { feature in it } ?: listOf(feature)

/**
 * [this] placement with [target] written as [expression]: a ring turns it about its axis through its pivot, and a pivot
 * moved takes a turn about a model's axis with it.
 */
private fun VolumePlacement.withNumber(target: Target, expression: String): VolumePlacement = when (target) {
    is Target.Carry -> copy(by = by.mapIndexed { index, written -> if (index == target.axis) expression else written })
    is Target.Turn -> copy(angle = expression, about = TurnAxis.Principal(Axis.entries[target.axis], pivot))
    is Target.TurnBy -> copy(angle = expression)
    is Target.Grow -> copy(scale = expression)
    is Target.Pivot -> pivot.mapIndexed { index, written -> if (index == target.axis) expression else written }.let { moved ->
        copy(pivot = moved, about = (about as? TurnAxis.Principal)?.copy(origin = moved) ?: about)
    }
    else -> this
}

/** [this] definition with its size [field] written as [expression]; one without that size stays as it is. */
private fun FeatureDefinition.withVolumeSize(field: SizeField, expression: String): FeatureDefinition = when (this) {
    is ExtrudeFeature -> withSize(field, expression)
    // A blend has one size, a fillet's radius or a chamfer's distance, whichever its size is drawn as.
    is BlendFeature -> copy(size = expression)
    // A solid made as a sphere has one size, its radius; one read from a file has none.
    is ImportedFeature -> if (field == SizeField.RADIUS && sphere != null) copy(shape = SolidShape.Sphere(expression)) else this
    is RevolveFeature -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is FaceMoveFeature -> if (field == SizeField.DISTANCE) copy(distance = expression) else this
    is PatternFeature -> withSize(field, expression)
    is ShellFeature -> if (field == SizeField.THICKNESS) copy(thickness = expression) else this
    is DraftFeature -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is FaceTurnFeature -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is FaceConstraintFeature -> if (field == sizeOf(holds)) copy(distance = expression) else this
    is SweepFeature -> if (field == SizeField.PORTION) copy(portion = expression) else this
    else -> this
}

/**
 * [this] definition with [target], a volume's size or the coordinate of an origin, written as
 * [expression]; a definition without that number stays as it is.
 */
internal fun FeatureDefinition.withNumber(target: Target, expression: String): FeatureDefinition {
    fun List<String>.with(axis: Int) = mapIndexed { index, written -> if (index == axis) expression else written }

    return when (target) {
        is Target.Size -> withVolumeSize(target.field, expression)
        is Target.Origin -> withOrigin(target.axis, expression)
        is Target.Point -> when (this) {
            is ConstructionFeature -> (datum as? Datum.ThroughPoints)?.let { through ->
                copy(
                    datum = through.copy(
                        points = through.points.mapIndexed { index, point ->
                            if (index ==
                                target.point
                            ) {
                                point.with(target.axis)
                            } else {
                                point
                            }
                        },
                    ),
                )
            } ?: this
            else -> this
        }
        is Target.SketchSize, is Target.SketchPoint, is Target.SketchRadius -> (this as? SketchFeature)?.let { sketch ->
            copy(sketch = sketch.sketch.withNumber(target, expression))
        } ?: this
        is Target.Carry, is Target.Turn, is Target.TurnBy, is Target.Grow, is Target.Pivot,
        is Target.Parameter, is Target.Control, is Target.Of, is Target.ElementOrigin, is Target.PartOrigin, is Target.FaceMove,
        -> this
    }
}

/** [this] sketch with its size, point coordinate or free radius [target] written as [expression], a coordinate or radius in millimetres. */
private fun SketchDefinition.withNumber(target: Target, expression: String): SketchDefinition {
    // A place kept in full may be written with an exponent, which no expression reads.
    val millimetres by lazy {
        expression.removeSuffix(" mm").trim().toDoubleOrNull()
            ?: evaluateExpression(expression, emptyMap()).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
    }
    return when (target) {
        is Target.SketchSize -> resizedAt(target.index, expression)
        is Target.SketchPoint -> millimetres?.let { at ->
            copy(
                points = points.map {
                    if (it.id != target.point) {
                        it
                    } else if (target.axis == 0) {
                        it.copy(x = at)
                    } else {
                        it.copy(y = at)
                    }
                },
            )
        } ?: this
        is Target.SketchRadius -> millimetres?.let { radius ->
            copy(
                curves = curves.map { curve ->
                    if (curve.id == target.curve) curve.withRadius(radius) else curve
                },
            )
        } ?: this
        else -> this
    }
}

/**
 * Hollows what is picked, as a shell, and selects it: the volumes [open]'s faces lie on, opened there, or [bodies]
 * closed all round.
 */
fun Session.shell(open: List<FaceKey>, bodies: List<BodyId>) = add(
    SHELL,
    ShellFeature(
        SHELL_THICKNESS,
        open.map {
            FaceReference(it.face.name.value)
        },
        bodies.takeIf { open.isEmpty() }.orEmpty(),
    ),
)

/** Drafts [faces] for pulling from a mould along the model's Z, as a draft, and selects it. */
fun Session.draft(faces: List<FaceKey>) = add(DRAFT, DraftFeature(faces.map { FaceReference(it.face.name.value) }, DRAFT_ANGLE))

private const val SHELL = "Shell"
private const val DRAFT = "Draft"

/** The walls a new shell starts with, and the angle a new draft tilts its faces by. */
private const val SHELL_THICKNESS = "2 mm"
private const val DRAFT_ANGLE = "3 deg"

/** Removes [feature] from the part; its bodies go with it, and the selection lets go of what is gone. */
fun Session.delete(feature: FeatureId) = change(part.deleting(feature))

/** This part without [feature]: what deleting it does, however it is asked for. */
fun Part.deleting(feature: FeatureId): Part = copy(features = features.filterNot { it.id == feature })

/**
 * Adds a feature named after [base], numbered past those already named so, and selects it. It is made in the innermost
 * element holding everything it acts on and depends on ([levelFor], owner reports 374, 450), which is opened where it is
 * outside the one being edited.
 */
fun Session.add(base: String, definition: FeatureDefinition): FeatureId {
    val level = part.levelFor(definition, view.editing, evaluation)
    val (next, id) = part.adding(freeName(base, part.features.map { it.name }), definition, element = level)
    change(next)
    if (!part.isWithin(level, view.editing)) view.enter(level)
    made(id)
    return id
}

/**
 * Goes to parameter [name], the part's or the document's, selecting the part, whose inspector shows both, with its row
 * ready to edit; false where there is none.
 */
fun Session.goToParameter(name: String): Boolean {
    if (part.parameters.none { it.name == name } && document.parameters.none { it.name == name }) return false
    view.select(Selection.Part(active))
    view.goingTo = name
    return true
}

/** Changes [feature] of the part being edited as [change] says: its name, definition, priority or whether it is suppressed. */
fun Session.update(feature: FeatureId, change: (Feature) -> Feature) = change(part.updating(feature, change))

/** [this] definition with coordinate [axis] of the origin that places it written as [expression]; one without stays as it is. */
private fun FeatureDefinition.withOrigin(axis: Int, expression: String): FeatureDefinition {
    fun List<String>.with(axis: Int) = mapIndexed { index, written -> if (index == axis) expression else written }

    // A principal plane's origin; any other plane is placed by what it follows.
    fun PlaneReference.withOrigin(axis: Int) = (this as? PlaneReference.Principal)?.let { it.copy(origin = it.origin.with(axis)) } ?: this
    return when (this) {
        is ExtrudeFeature -> copy(origin = origin.with(axis))
        is SketchFeature -> copy(sketch = sketch.copy(origin = sketch.origin.with(axis)))
        is ConstructionFeature -> copy(
            datum = when (val datum = datum) {
                is Datum.Plane -> datum.copy(origin = datum.origin.with(axis))
                is Datum.Line -> datum.copy(origin = datum.origin.with(axis))
                is Datum.Point -> datum.copy(origin = datum.origin.with(axis))
                is Datum.ThroughPoints -> datum.copy(points = listOf(datum.origin.with(axis)) + datum.points.drop(1))
                // Placed in its face's axes, a plane on a face has no world origin a handle moves.
                is Datum.OnFace, is Datum.Fixed, is Datum.OnAxis, is Datum.FixedLine, is Datum.Between, is Datum.Centroid,
                is Datum.Through,
                -> datum
            },
        )
        is CodeFeature -> copy(origin = origin.with(axis))
        is ImportedFeature -> copy(origin = origin.with(axis))
        is DraftFeature -> copy(origin = origin.with(axis))
        is PatternFeature -> copy(
            placement =
            (placement as? Placement.Around)?.let { it.copy(origin = it.origin.with(axis)) } ?: placement,
        )
        is MirrorFeature -> copy(plane = plane.withOrigin(axis))
        is PlaneCutFeature -> copy(plane = plane.withOrigin(axis))
        is FaceMoveFeature, is FaceTurnFeature, is FaceConstraintFeature, is BlendFeature, is RevolveFeature, is ShellFeature,
        is SweepFeature, is FaceDeleteFeature,
        -> this
    }
}
