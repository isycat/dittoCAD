package dittocad.model.document

import dittocad.code.Frontend
import dittocad.code.MathFunction
import dittocad.code.renamedInMaths

/**
 * [this] with the parameter [from] of [part], or of the document where [part] is null, named [to], and every expression
 * and script that reads it reading [to]: parameters' own expressions, features' sizes, origins and placements, sketches'
 * dimensions, elements' and parts' origins, and the model parameters [scripts] read. A part's own parameter of that
 * name hides the document's from it, so a part that has one is left as it is. Fails with the reason, changing nothing,
 * where [to] is not a name, is a parameter already, or would be hidden where [from] is read.
 */
fun Document.renamingParameter(part: PartId?, from: String, to: String, scripts: Frontend): ParameterRenaming {
    val holder = part?.let { id -> parts.firstOrNull { it.id == id }?.parameters } ?: parameters
    val reading = if (part == null) parts.filter { p -> p.parameters.none { it.name == from } } else parts.filter { it.id == part }
    val problem = when {
        holder.none { it.name == from } -> "there is no parameter $from"
        !isName(to) -> "'$to' is not a name: a letter or _, then letters, digits or _"
        holder.any { it.name == to } -> "$to is already a parameter"
        MathFunction.named(to) != null -> "$to is a function or a constant of the maths"
        reading.any { p -> p.parameters.any { it.name == to } } -> "$to is a parameter of a part that reads $from"
        else -> null
    }
    if (problem != null) return ParameterRenaming.Refused(problem)
    val rename = Rename(from, to, scripts)
    val renamedParts = parts.map { p ->
        when {
            p !in reading -> p
            part == null -> rename.part(p)
            else -> rename.part(p).copy(parameters = p.parameters.map { rename.parameter(it, named = true) })
        }
    }
    val unreadable = rename.unreadable
    if (unreadable.isNotEmpty()) {
        return ParameterRenaming.Refused("$to is declared where ${unreadable.joinToString()} reads $from")
    }
    val document = copy(
        parts = renamedParts,
        parameters = if (part == null) parameters.map { rename.parameter(it, named = true) } else parameters,
    )
    return ParameterRenaming.Renamed(document)
}

/** What renaming a parameter came to: the document renamed, or why it was not. */
sealed interface ParameterRenaming {
    data class Renamed(val document: Document) : ParameterRenaming

    data class Refused(val reason: String) : ParameterRenaming
}

private fun isName(text: String) =
    text.isNotEmpty() && (text[0].isLetter() || text[0] == '_') && text.all { it.isLetterOrDigit() || it == '_' }

/** Every expression of a part, written anew with [from] read as [to]; the scripts that cannot be, by name, in [unreadable]. */
private class Rename(private val from: String, private val to: String, private val scripts: Frontend) {
    val unreadable = ArrayList<String>()

    private fun maths(text: String): String = renamedInMaths(text, from, to)

    private fun all(texts: List<String>) = texts.map(::maths)

    /** [parameter] with its expression renamed, and itself where it is [from] and [named]. */
    fun parameter(parameter: Parameter, named: Boolean) = parameter.copy(
        name = if (named && parameter.name == from) to else parameter.name,
        expression = maths(parameter.expression),
    )

    fun part(part: Part) = part.copy(
        parameters = part.parameters.map { parameter(it, named = false) },
        elements = part.elements.map { it.copy(location = all(it.location), rotation = all(it.rotation), origin = all(it.origin)) },
        features = part.features.map { feature ->
            feature.copy(
                definition = definition(feature.name, feature.definition),
                location = all(feature.location),
                rotation = all(feature.rotation),
                origin = all(feature.origin),
                scale = maths(feature.scale),
                mirroredIn = feature.mirroredIn?.let(::plane),
            )
        },
    )

    private fun definition(name: String, definition: FeatureDefinition): FeatureDefinition = when (definition) {
        is ExtrudeFeature -> definition.copy(
            profile = profile(definition.profile),
            distance = maths(definition.distance),
            origin = all(definition.origin),
        )
        is CodeFeature -> definition.copy(source = script(name, definition.source), origin = all(definition.origin))
        is FaceMoveFeature -> definition.copy(
            distance = maths(definition.distance),
            rotations = definition.rotations.map { rotation ->
                rotation.copy(
                    angle = maths(rotation.angle),
                    about = (rotation.about as? RotationAxis.Principal)?.let { it.copy(origin = all(it.origin)) } ?: rotation.about,
                )
            },
            locations = definition.locations.map { it.copy(location = all(it.location)) },
        )
        is FaceConstraintFeature -> definition.copy(distance = maths(definition.distance))
        is PatternFeature -> definition.copy(
            count = maths(definition.count),
            placement = placement(definition.placement),
            across = definition.across?.let { it.copy(spacing = maths(it.spacing), count = maths(it.count)) },
        )
        is MirrorFeature -> definition.copy(plane = plane(definition.plane))
        is RevolveFeature -> definition.copy(profile = profile(definition.profile), angle = maths(definition.angle))
        is SweepFeature -> definition.copy(profile = profile(definition.profile))
        is ShellFeature -> definition.copy(thickness = maths(definition.thickness))
        is DraftFeature -> definition.copy(angle = maths(definition.angle), origin = all(definition.origin))
        is BlendFeature -> definition.copy(size = maths(definition.size))
        is PlaneCutFeature -> definition.copy(plane = plane(definition.plane))
        is ConstructionFeature -> definition.copy(datum = datum(definition.datum))
        is SketchFeature -> definition.copy(sketch = sketch(definition.sketch))
        is ImportedFeature -> definition.copy(
            origin = all(definition.origin),
            shape = (definition.shape as? SolidShape.Sphere)?.let { SolidShape.Sphere(maths(it.radius)) } ?: definition.shape,
        )
        is FaceDeleteFeature -> definition
    }

    private fun script(name: String, source: String): String =
        scripts.withModelNameRenamed(source, from, to) ?: source.also { unreadable += "'$name'" }

    private fun profile(profile: ProfileDefinition): ProfileDefinition = when (profile) {
        is ProfileDefinition.Rectangle -> profile.copy(width = maths(profile.width), height = maths(profile.height))
        is ProfileDefinition.Circle -> profile.copy(radius = maths(profile.radius))
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> profile
    }

    private fun placement(placement: Placement): Placement = when (placement) {
        is Placement.Along -> placement.copy(spacing = maths(placement.spacing))
        is Placement.Around -> placement.copy(origin = all(placement.origin), angle = maths(placement.angle))
        is Placement.Path -> placement.copy(distance = placement.distance?.let(::maths))
    }

    private fun plane(plane: PlaneReference): PlaneReference = when (plane) {
        is PlaneReference.Principal -> plane.copy(origin = all(plane.origin))
        is PlaneReference.Construction, is PlaneReference.Face, is PlaneReference.Fixed -> plane
    }

    private fun datum(datum: Datum): Datum = when (datum) {
        is Datum.Plane -> datum.copy(origin = all(datum.origin))
        is Datum.Line -> datum.copy(origin = all(datum.origin))
        is Datum.Point -> datum.copy(origin = all(datum.origin))
        is Datum.ThroughPoints -> datum.copy(points = datum.points.map(::all))
        is Datum.OnFace -> datum.copy(origin = all(datum.origin))
        is Datum.Fixed -> datum.copy(origin = all(datum.origin))
        is Datum.AtAngle -> datum.copy(angle = maths(datum.angle))
        is Datum.Between -> datum.copy(along = datum.along?.let(::maths))
        is Datum.OnAxis, is Datum.FixedLine, is Datum.Centroid, is Datum.Through -> datum
    }

    private fun sketch(sketch: SketchDefinition): SketchDefinition = sketch.copy(
        origin = all(sketch.origin),
        curves = sketch.curves.map { curve -> curve.renamed(from, to) ?: curve.also { unreadable += "curve ${it.id}" } },
        constraints = sketch.constraints.map(::constraint),
        texts = sketch.texts.map { it.copy(height = maths(it.height), angle = maths(it.angle)) },
        space = sketch.space?.let { space -> space.copy(constraints = space.constraints.map(::spaceConstraint)) },
    )

    private fun spaceConstraint(constraint: SpaceConstraint): SpaceConstraint = when (constraint) {
        is SpaceConstraint.Distance -> constraint.copy(value = maths(constraint.value))
        is SpaceConstraint.Length -> constraint.copy(value = maths(constraint.value))
        is SpaceConstraint.Angle -> constraint.copy(value = maths(constraint.value))
        is SpaceConstraint.On -> constraint.copy(value = constraint.value?.let(::maths))
        is SpaceConstraint.Coincident, is SpaceConstraint.Along, is SpaceConstraint.Parallel, is SpaceConstraint.Perpendicular,
        is SpaceConstraint.AlongFace, is SpaceConstraint.Fixed,
        -> constraint
    }

    private fun constraint(constraint: SketchConstraint): SketchConstraint = when (constraint) {
        is SketchConstraint.Distance -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.HorizontalDistance -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.VerticalDistance -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.Radius -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.Angle -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.Offset -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.PointGap -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.CurveGap -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.LinearPattern -> constraint.copy(value = maths(constraint.value))
        is SketchConstraint.CircularPattern -> constraint.copy(value = maths(constraint.value))
        else -> constraint
    }
}
