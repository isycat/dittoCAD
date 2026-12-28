package dittocad.ui

import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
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
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SolidShape
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.assembly
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.made
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withRunSized
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.partAlong
import kotlin.math.abs

/**
 * [feature] set to act on [body], or not, whatever stands there: one kept out is let in again, or one its tool volume
 * only touches let in by an include; one let in by an include is let go, or one it meets kept out by an exclude.
 */
fun Session.setActsOn(feature: FeatureId, body: BodyId, on: Boolean) = update(feature) { current ->
    val scope = current.definition.targets ?: return@update current
    current.copy(definition = current.definition.withTargets(scope.switched(body, on)))
}

/** [document] with what [changes] set, of [feature] or of no feature, as [dragTo] sets them. */
internal fun Session.dragged(document: Document, feature: FeatureId?, changes: List<Change>): Document =
    changes.fold(document) { document, step ->
        when (val target = step.number) {
            is Target.Along -> along(document, target, step.expression)
            is Target.Spin -> spun(target, step.expression)
            is Target.FaceSpin -> faceSpun(target, step.expression)
            is Target.Location -> located(document, target.mover, target.axis, step.expression, rotation = false)
            is Target.Rotation -> located(document, target.mover, target.axis, step.expression, rotation = true)
            // A volume grows about its origin: one as made has its middle given it first, as its handle stands there.
            is Target.Grow -> centred(document, Mover.Volume(checkNotNull(feature))).updatingPart(active) { next ->
                next.updating(feature) { it.copy(scale = step.expression) }
            }
            // The offset of the link part a construction is made around is its value, as an angle or a distance.
            is Target.Size -> feature?.takeIf { part.featureOrNull(it)?.definition?.let(::leadingSize) == null }
                ?.let { document.leadingLink(active, it) }?.takeIf { target.field == it.leadingField }
                ?.let { document.withOffset(it, step.expression) }
                ?: document.updatingPart(active) { next -> withChange(next, feature, target, step.expression) }
            else -> document.updatingPart(active) { next -> withChange(next, feature, target, step.expression) }
        }
    }

/** [document] with [target]'s movers carried along its direction so the first's handle stands [expression] along it. */
private fun Session.along(document: Document, target: Target.Along, expression: String): Document {
    val first = target.movers.firstOrNull() ?: return document
    val wanted = lengthOf(expression, evaluation.parameters.inScope) ?: return document
    val at = placeOf(first, document).point(originOf(first, document))
    val by = target.direction * (wanted - (at dot target.direction))
    return moving(document, target.movers, Transform.translation(by))
}

/** The document as the drag began, [target]'s movers turned about its line by [expression], an angle. */
private fun Session.spun(target: Target.Spin, expression: String): Document {
    val angle = quantityOf(expression, evaluation.parameters.inScope, Dimension.ANGLE)?.value ?: return document
    // A face turned is its rotation about the line, never a carrying of it.
    val (faces, others) = target.movers.partition { it is Mover.Face }
    val turned = faces.fold(gestureFrom) { so, face -> faceTurned(so, face as Mover.Face, target.about, angle) }
    return moving(turned, others, Transform.rotation(target.about.direction, angle, target.about.origin))
}

/** [document] with coordinate or angle [axis] of [mover]'s location, or its rotation, written as [expression]. */
private fun Session.located(document: Document, mover: Mover, axis: Int, expression: String, rotation: Boolean): Document {
    if (mover is Mover.Part) return partLocated(document, mover, axis, expression, rotation)
    val centred = centred(document, mover)
    val thing = locatedOf(centred, mover) ?: return document
    val moved = if (rotation) {
        thing.located(rotation = thing.rotation.setting(axis, expression))
    } else {
        thing.located(location = thing.location.setting(axis, expression))
    }
    return centred.updatingPart(active) { held ->
        when (moved) {
            is dittocad.model.document.Element -> held.copy(elements = held.elements.map { if (it.id == moved.id) moved else it })
            is dittocad.model.document.Feature -> held.updating(moved.id) { moved }
            else -> held
        }
    }
}

/** [document] with coordinate or angle [axis] of part [mover]'s place set to [expression], in numbers, as a part's place is kept. */
private fun Session.partLocated(document: Document, mover: Mover.Part, axis: Int, expression: String, rotation: Boolean): Document {
    val values = evaluation.parameters.ofDocument
    val place = Joining.placementOf(document, mover.part)
    val turn = Locating.rotationOf(place)
    val next = if (rotation) {
        val angle = quantityOf(expression, values, Dimension.ANGLE)?.value ?: return document
        Locating.transformOf(place.translation, turn.with(axis, angle))
    } else {
        val length = lengthOf(expression, values) ?: return document
        Locating.transformOf(place.translation.with(axis, length), turn)
    }
    return Joining.placing(document, mapOf(mover.part to next))
}

private fun Vec3.with(axis: Int, value: Double) = when (axis) {
    0 -> copy(x = value)
    1 -> copy(y = value)
    else -> copy(z = value)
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
    // The first step of a drag adds the face move, the next ones change it; it goes where the face's maker is.
    is Target.FaceMove -> part.faceMoving(target.face, target.body)?.let { moving ->
        part.updating(moving) { it.made((it.definition as FaceMoveFeature).copy(distance = expression)) }
    }
        ?: part.pressingOrPulling(
            target.face,
            expression,
            faceMoveLevel(target.face),
            target.body,
        ).first
    is Target.Control -> part.updating(checkNotNull(feature)) { current ->
        val code = current.definition as CodeFeature
        val written = ControlValue.parse(expression)?.let { scripts.withControl(code.source, target.id, it).valueOrNull() }
        current.copy(definition = code.copy(source = written ?: code.source))
    }
    is Target.Of -> withChange(part, target.feature, target.inner, expression)
    is Target.Run -> part.withRunSized(target.run, expression).first
    else -> part.updating(checkNotNull(feature)) { current -> current.made(current.definition.withNumber(target, expression)) }
}

/** [this] prism with wall [index] standing [expression] out from a regular one's; anything else stays as it is. */
private fun FeatureDefinition.withWall(index: Int, expression: String): FeatureDefinition {
    val prism = this as? ExtrudeFeature ?: return this
    val polygon = prism.profile as? ProfileDefinition.Polygon ?: return this
    if (index !in polygon.walls.indices) return this
    return prism.copy(profile = polygon.copy(walls = polygon.walls.mapIndexed { at, wall -> if (at == index) expression else wall }))
}

/** [this] definition with its size [field] written as [expression]; one without that size stays as it is. */
private fun FeatureDefinition.withVolumeSize(field: SizeField, expression: String): FeatureDefinition = when (this) {
    is ExtrudeFeature -> withSize(field, expression)
    is BlendFeature -> if (field == SizeField.SECOND_DISTANCE) copy(second = expression) else copy(size = expression)
    // A solid made as a sphere has one size, its radius; one read from a file has none.
    is ImportedFeature -> if (field == SizeField.RADIUS && sphere != null) copy(shape = SolidShape.Sphere(expression)) else this
    is RevolveFeature -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is FaceMoveFeature -> if (field == SizeField.DISTANCE) copy(distance = expression) else this
    is PatternFeature -> withSize(field, expression)
    is ShellFeature -> if (field == SizeField.THICKNESS) copy(thickness = expression) else this
    is DraftFeature -> if (field == SizeField.ANGLE) copy(angle = expression) else this
    is SweepFeature -> if (field == SizeField.PORTION) copy(portion = expression) else this
    is ConstructionFeature -> copy(datum = datum.withLeading(field, expression))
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
        is Target.Wall -> withWall(target.index, expression)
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
        // A half of a blend a cut divided has a size of its own once unlinked, kept on the blend (owner, 2026-11-19).
        is Target.Half -> (this as? BlendFeature)?.let { blend ->
            blend.copy(
                forks = blend.forks.map {
                    when {
                        it.at != target.at -> it
                        target.field == SizeField.SECOND_DISTANCE -> it.copy(second = expression)
                        else -> it.copy(size = expression)
                    }
                },
            )
        } ?: this
        is Target.Along, is Target.Spin, is Target.Location, is Target.Rotation, is Target.Grow, is Target.FaceSpin,
        is Target.Parameter, is Target.Control, is Target.Of, is Target.FaceMove, is Target.Run,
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
            FaceReference(it.name.value)
        },
        bodies.takeIf { open.isEmpty() }.orEmpty(),
    ),
)

/**
 * Drafts [faces] for pulling from a mould, as a draft, and selects it: pulled square to the first of the part's XY, XZ
 * and YZ planes that every face can be drafted from, so the draft is made rather than failing; the XY plane where none.
 */
fun Session.draft(faces: List<FaceKey>) =
    add(DRAFT, DraftFeature(faces.map { FaceReference(it.name.value) }, DRAFT_ANGLE, PlaneReference.Principal(neutralFor(faces))))

/**
 * The first of the part's planes square to a pull that drafts every one of [faces]: a flat face runs along the pull, a
 * round one's axis is the pull. Faces of other shapes leave the choice to the rest.
 */
@OptIn(InPart::class)
private fun neutralFor(faces: List<FaceKey>): SketchPlane {
    val flat = faces.mapNotNull { key -> (key.face.surface as? Plane)?.let { key.partAlong(it.frame.z) } }
    val round = faces.mapNotNull { key -> (key.face.surface as? Cylinder)?.let { key.partAlong(it.frame.z) } }
    val angular = Tolerance.DEFAULT.angular
    return NEUTRAL_PLANES.firstOrNull { (pull, _) ->
        flat.all { abs(it dot pull) <= angular } && round.all { (it cross pull).length <= angular }
    }?.second ?: SketchPlane.XY
}

/** The part's planes a draft can be pulled square to, each with its pull, in the order a new draft tries them. */
private val NEUTRAL_PLANES = listOf(Vec3.Z to SketchPlane.XY, Vec3.Y to SketchPlane.XZ, Vec3.X to SketchPlane.YZ)

private val SHELL: String get() = Language.spoken.shell()
private val DRAFT: String get() = Language.spoken.draft()

/** The walls a new shell starts with, and the angle a new draft tilts its faces by. */
internal const val SHELL_THICKNESS = "2 mm"
internal val DRAFT_ANGLE: String get() = Language.spoken.t3Deg2()

/**
 * Removes [feature] from the part with the edits made in place to its volumes (report 652); its bodies go with it, and
 * the selection lets go of what is gone. Where other features build on it, it asks first what to do with them.
 */
fun Session.delete(feature: FeatureId) = deleteAsking(setOf(feature))

/** This part without [feature] and the edits made in place to what it makes: what deleting it does, however it is asked for. */
fun Part.deleting(feature: FeatureId): Part = removing(setOf(feature))

/**
 * Adds a feature named after [base], numbered past those already named so, and selects it. It is made in the innermost
 * element holding everything it acts on and depends on ([levelFor], owner reports 374, 450), which is opened where it is
 * outside the one being edited. Shown by an operation still open, it is not [select]ed: what is picked is its inputs.
 * Where [tied] is given, it stands and is tied as that says.
 */
fun Session.add(base: String, definition: FeatureDefinition, select: Boolean = true, tied: ((FeatureId) -> TiedPlace)? = null): FeatureId {
    val level = part.levelFor(definition, view.editing, evaluation)
    val (next, id) = part.made(freeName(base, part.features.map { it.name }), definition, level)
    // Tied as it is made, by the links a construction way ties it with: one edit.
    changeDocument(document.updatingPart(active) { next }.let { made -> tied?.let { made.tying(active, id, it(id)) } ?: made })
    if (!part.isWithin(level, view.editing)) view.enter(level)
    if (select) made(id)
    return id
}

/**
 * Goes to parameter [name], the part's, an assembly's or the document's, selecting the part, whose inspector shows its own
 * and the document's, or the assembly that gives it, with its row ready to edit; false where there is none.
 */
fun Session.goToParameter(name: String): Boolean {
    // The nearest that gives it: the part, an assembly it is in, whose own table its assembly shows, or the document.
    val holder = if (part.parameters.any { it.name == name }) {
        null
    } else {
        document.assembliesHolding(active).firstOrNull { id -> document.assembly(id).parameters.any { it.name == name } }
    }
    if (holder == null && part.parameters.none { it.name == name } && document.parameters.none { it.name == name }) return false
    view.select(holder?.let(Selection::Assembly) ?: Selection.Part(active))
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
                is Datum.Through, is Datum.AtAngle,
                -> datum
            },
        )
        is CodeFeature -> copy(origin = origin.with(axis))
        is ImportedFeature -> copy(origin = origin.with(axis))
        is DraftFeature -> copy(plane = plane.withOrigin(axis))
        is PatternFeature -> copy(
            placement =
            (placement as? Placement.Around)?.let { it.copy(origin = it.origin.with(axis)) } ?: placement,
        )
        is MirrorFeature -> copy(plane = plane.withOrigin(axis))
        is PlaneCutFeature -> copy(plane = plane.withOrigin(axis))
        is FaceMoveFeature, is FaceConstraintFeature, is BlendFeature, is RevolveFeature, is ShellFeature,
        is SweepFeature, is LoftFeature, is FaceDeleteFeature,
        -> this
    }
}
