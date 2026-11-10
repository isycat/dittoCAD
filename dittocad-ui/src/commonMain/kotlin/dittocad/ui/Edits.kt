package dittocad.ui

import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.targets
import dittocad.model.document.withTargets
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey

/** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
fun Session.toggleExclude(feature: FeatureId, body: BodyId) = update(feature) { current ->
    val scope = current.definition.targets ?: return@update current
    val toggled = scope.copy(exclude = if (body in scope.exclude) scope.exclude - body else scope.exclude + body)
    current.copy(definition = current.definition.withTargets(toggled))
}

/**
 * Sets, as one change, what one step of a drag on a handle sets: [feature]'s numbers, or the parameters that give them,
 * or an element's or a part's origin, which a handle of no feature, [feature] null, sets.
 */
fun Session.dragTo(feature: FeatureId?, changes: List<Change>) = changeDocument(
    changes.fold(document) { document, step ->
        when (val target = step.number) {
            is Target.PartOrigin -> document.updatingPart(target.part) { it.copy(origin = it.origin.setting(target.axis, step.expression)) }
            else -> document.updatingPart(active) { next -> withChange(next, feature, target, step.expression) }
        }
    },
)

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
    // The first step of a drag adds the press-pull, the next ones change it; it goes where the face's maker is.
    is Target.PressPull -> part.features.firstOrNull { feature ->
        (feature.definition as? FeatureDefinition.PressPull)?.let { it.face.value == target.face.value && it.body == target.body } == true
    }?.let { pressing ->
        part.updating(pressing.id) { it.copy(definition = (it.definition as FeatureDefinition.PressPull).copy(distance = expression)) }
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
        val code = current.definition as FeatureDefinition.Code
        val written = ControlValue.parse(expression)?.let { scripts.withControl(code.source, target.id, it).valueOrNull() }
        current.copy(definition = code.copy(source = written ?: code.source))
    }
    is Target.Of -> part.updating(target.feature) { current ->
        current.copy(definition = current.definition.withNumber(target.inner, expression))
    }
    else -> part.updating(checkNotNull(feature)) { current -> current.copy(definition = current.definition.withNumber(target, expression)) }
}

/** [this] definition with its size [field] written as [expression]; one without that size stays as it is. */
private fun FeatureDefinition.withVolumeSize(field: SizeField, expression: String): FeatureDefinition = when (this) {
    is FeatureDefinition.Extrude -> withSize(field, expression)
    // A blend has one size, a fillet's radius or a chamfer's distance, whichever its size is drawn as.
    is FeatureDefinition.Blend -> copy(size = expression)
    is FeatureDefinition.Revolve -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is FeatureDefinition.PressPull -> if (field == SizeField.DISTANCE) copy(distance = expression) else this
    is FeatureDefinition.Pattern -> withSize(field, expression)
    is FeatureDefinition.Shell -> if (field == SizeField.THICKNESS) copy(thickness = expression) else this
    is FeatureDefinition.Draft -> if (field == SizeField.ANGLE) copy(angle = expression) else this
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
            is FeatureDefinition.Construction -> (datum as? Datum.ThroughPoints)?.let { through ->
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
        is Target.SketchSize, is Target.SketchPoint, is Target.SketchRadius -> (this as? FeatureDefinition.Sketch)?.let { sketch ->
            copy(sketch = sketch.sketch.withNumber(target, expression))
        } ?: this
        is Target.Parameter, is Target.Control, is Target.Of, is Target.ElementOrigin, is Target.PartOrigin, is Target.PressPull -> this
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
        is Target.SketchSize -> copy(
            constraints = constraints.mapIndexed { index, c ->
                if (index ==
                    target.index
                ) {
                    resized(c, expression)
                } else {
                    c
                }
            },
        )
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
                    when {
                        curve.id != target.curve -> curve
                        curve is SketchCurve.Circle -> curve.copy(radius = radius)
                        curve is SketchCurve.Arc -> curve.copy(radius = radius)
                        else -> curve
                    }
                },
            )
        } ?: this
        else -> this
    }
}

/**
 * Adds a blend of [shape] on [edges], each named by the two faces it lies between, and selects it for its size to be
 * set; an edge that does not lie between two faces is left out.
 */
fun Session.blend(edges: List<EdgeKey>, shape: BlendShape) {
    val named = edges.mapNotNull { key ->
        key.faces.map {
            FaceReference(it.value)
        }.sortedBy { it.value }.takeIf { it.size == 2 }?.let { (first, second) -> EdgeReference(first, second) }
    }.distinct()
    if (named.isEmpty()) return
    add(shape.word.replaceFirstChar(Char::uppercase), FeatureDefinition.Blend(named, BLEND_SIZE, shape))
}

/**
 * Hollows what is picked, as a shell, and selects it: the volumes [open]'s faces lie on, opened there, or [bodies]
 * closed all round.
 */
fun Session.shell(open: List<FaceKey>, bodies: List<BodyId>) = add(
    SHELL,
    FeatureDefinition.Shell(
        SHELL_THICKNESS,
        open.map {
            FaceReference(it.face.name.value)
        },
        bodies.takeIf { open.isEmpty() }.orEmpty(),
    ),
)

/** Drafts [faces] for pulling from a mould along the model's Z, as a draft, and selects it. */
fun Session.draft(faces: List<FaceKey>) = add(DRAFT, FeatureDefinition.Draft(faces.map { FaceReference(it.face.name.value) }, DRAFT_ANGLE))

private const val SHELL = "Shell"
private const val DRAFT = "Draft"

/** The walls a new shell starts with, and the angle a new draft tilts its faces by. */
private const val SHELL_THICKNESS = "2 mm"
private const val DRAFT_ANGLE = "3 deg"

/** The size a new blend starts at: a radius, or a distance along each face. */
private const val BLEND_SIZE = "2 mm"

/** Removes [feature] from the part; its bodies go with it, and the selection lets go of what is gone. */
fun Session.delete(feature: FeatureId) = change(part.copy(features = part.features.filterNot { it.id == feature }))

/** Adds a feature named after [base], numbered past those already named so, to the element being edited, and selects it. */
fun Session.add(base: String, definition: FeatureDefinition) {
    val (next, id) = part.adding(freeName(base, part.features.map { it.name }), definition, element = view.editing)
    change(next)
    view.select(Selection.Feature(id))
}

/** Goes to parameter [name], the part's or the document's, showing them with its row ready to edit; false where there is none. */
fun Session.goToParameter(name: String): Boolean {
    if (part.parameters.none { it.name == name } && document.parameters.none { it.name == name }) return false
    view.select(Selection.Empty)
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
        is FeatureDefinition.Extrude -> copy(origin = origin.with(axis))
        is FeatureDefinition.Sketch -> copy(sketch = sketch.copy(origin = sketch.origin.with(axis)))
        is FeatureDefinition.Construction -> copy(
            datum = when (val datum = datum) {
                is Datum.Plane -> datum.copy(origin = datum.origin.with(axis))
                is Datum.Line -> datum.copy(origin = datum.origin.with(axis))
                is Datum.Point -> datum.copy(origin = datum.origin.with(axis))
                is Datum.ThroughPoints -> datum.copy(points = listOf(datum.origin.with(axis)) + datum.points.drop(1))
                // Placed in its face's axes, a plane on a face has no world origin a handle moves.
                is Datum.OnFace, is Datum.Fixed -> datum
            },
        )
        is FeatureDefinition.Code -> copy(origin = origin.with(axis))
        is FeatureDefinition.Draft -> copy(origin = origin.with(axis))
        is FeatureDefinition.Pattern -> copy(
            placement =
            (placement as? Placement.Around)?.let { it.copy(origin = it.origin.with(axis)) } ?: placement,
        )
        is FeatureDefinition.Mirror -> copy(plane = plane.withOrigin(axis))
        is FeatureDefinition.PlaneCut -> copy(plane = plane.withOrigin(axis))
        is FeatureDefinition.PressPull, is FeatureDefinition.Blend, is FeatureDefinition.Revolve, is FeatureDefinition.Shell,
        is FeatureDefinition.Imported, is FeatureDefinition.Sweep,
        -> this
    }
}
