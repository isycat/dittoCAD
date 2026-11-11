package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.TargetMode
import dittocad.model.document.targets
import dittocad.model.document.withTargets
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * What a feature acts on, as a click in its edit context picks it (report 285): a blend's edges and faces, an
 * operation's targets, a path's curves, a profile's regions. A click on one adds it, a click on one it has takes it away.
 */
sealed interface Input {
    data class Edge(val edge: EdgeReference) : Input

    data class Face(val face: FaceReference) : Input

    data class Target(val body: BodyId) : Input

    data class Curve(val curve: SketchCurveKey) : Input

    data class Region(val sketch: FeatureId, val region: String) : Input
}

/** The feature whose edit context is open, and the input of it a click would add or take away now, lit (report 285). */
class ContextPicking(val feature: FeatureId) {
    var hovered: Input? by mutableStateOf(null)
}

/** What is under the pointer in an edit context: the model's face, edge or vertex, a sketch's curve, a profile's region. */
class Under(val pick: Pick?, val curve: SketchCurveKey? = null, val region: Input.Region? = null)

/**
 * The input of [feature] a click on [under] adds or takes away, or null where it is on nothing [feature] acts on: a
 * curve where it runs along a path, a region of its profile's sketch, else what of the model a blend or an operation
 * takes.
 */
fun Session.inputAt(feature: FeatureId, under: Under): Input? {
    val definition = definitionOf(feature) ?: return null
    return under.curve?.takeIf { pathOf(feature) != null }?.let(Input::Curve)
        ?: under.region?.takeIf { it.sketch == profileOf(definition)?.sketch }
        ?: (definition as? FeatureDefinition.Blend)?.let { blendInputAt(feature, it, under.pick) }
        ?: definition.targets?.let { targetAt(under.pick) }
}

/** Whether [feature] acts on [input] now. */
fun Session.has(feature: FeatureId, input: Input): Boolean {
    val definition = definitionOf(feature)
    return when (input) {
        is Input.Edge -> (definition as? FeatureDefinition.Blend)?.edges.orEmpty().contains(input.edge)
        is Input.Face -> (definition as? FeatureDefinition.Blend)?.faces.orEmpty().contains(input.face)
        is Input.Target -> input.body in evaluation.targetsOf(feature)?.targets.orEmpty()
        is Input.Curve -> pathOf(feature)?.let { it.sketch == input.curve.sketch && input.curve.curve in it.curves } == true
        is Input.Region -> definition?.let(::profileOf)?.let { it.sketch == input.sketch && input.region in regionsIn(it) } == true
    }
}

/**
 * Adds [input] to what [feature] acts on, or takes it away where it has it, as one change. The last of a blend's edges
 * and faces, a profile's regions or a path's curves stays: a feature acting on none of them would make nothing.
 */
fun Session.toggleInput(feature: FeatureId, input: Input) {
    val on = has(feature, input)
    if (input is Input.Curve) return pickCurve(feature, input.curve, adding = true, joined = false)
    update(feature) { current ->
        val definition = current.definition
        val next = when (input) {
            is Input.Edge, is Input.Face -> (definition as? FeatureDefinition.Blend)?.let { toggled(it, input, on) }
            is Input.Target -> definition.targets?.let { definition.withTargets(toggled(it, input.body, on)) }
            is Input.Region -> profileOf(definition)?.let { profile -> withProfile(definition, toggled(profile, input.region, on)) }
            is Input.Curve -> null
        }
        next?.let { current.copy(definition = it) } ?: current
    }
}

/**
 * The faces shown that stand for what the feature whose edit context is open acts on, marked as picked faces are: an
 * operation's targets, a blend's faces and those it made.
 */
fun Session.contextFaces(): List<FaceKey> {
    val feature = view.inContext?.feature ?: return emptyList()
    val definition = definitionOf(feature)
    val targets = definition?.targets?.let { evaluation.targetsOf(feature)?.targets.orEmpty().map { it.value }.toSet() }.orEmpty()
    val blend = definition as? FeatureDefinition.Blend
    val faces = blend?.faces.orEmpty().map { FaceName(it.value) }
    return view.shown.faces.filter { key ->
        key.body in targets || (blend != null && makerOf(key.face.name) == feature) || faces.any { it in key.face.origins }
    }
}

/** [feature]'s definition, where the part has it. */
internal fun Session.definitionOf(feature: FeatureId) = part.features.firstOrNull { it.id == feature }?.definition

private fun toggled(blend: FeatureDefinition.Blend, input: Input, on: Boolean): FeatureDefinition.Blend {
    val next = when (input) {
        is Input.Edge -> blend.copy(edges = if (on) blend.edges - input.edge else blend.edges + input.edge)
        is Input.Face -> blend.copy(faces = if (on) blend.faces - input.face else blend.faces + input.face)
        else -> blend
    }
    return next.takeIf { it.edges.isNotEmpty() || it.faces.isNotEmpty() || it.bodies.isNotEmpty() } ?: blend
}

// Kept out whatever the geometry where taken away, kept in whatever it is where added.
private fun toggled(scope: dittocad.model.document.TargetScope, body: BodyId, on: Boolean) = if (on) {
    scope.copy(
        include = scope.include - body,
        exclude = if (scope.mode ==
            TargetMode.INFERRED
        ) {
            (scope.exclude + body).distinct()
        } else {
            scope.exclude
        },
    )
} else {
    scope.copy(include = (scope.include + body).distinct(), exclude = scope.exclude - body)
}

/** A body under [pick] an operation can act on: any of the part's but a tool volume. */
private fun Session.targetAt(pick: Pick?): Input.Target? = when (pick) {
    is Pick.OnFace -> pick.key.body
    is Pick.OnEdge -> pick.key.body
    is Pick.OnVertex -> pick.key.body
    else -> null
}?.takeIf { toolOf(it) == null && !view.drawing.ofAnother(it) }?.let { Input.Target(BodyId(it)) }

/**
 * What of blend [feature], [blend], [pick] is on: an edge, a face, or a face the blend made, which stands for the edge
 * it rounds, or the face that edge was blended round; a corner the blend made stands for nothing.
 */
private fun Session.blendInputAt(feature: FeatureId, blend: FeatureDefinition.Blend, pick: Pick?): Input? = when (pick) {
    is Pick.OnEdge -> edgeReferenceOf(pick.key)?.let { edge -> blend.edges.firstOrNull { it == edge } ?: edge }?.let(Input::Edge)
    is Pick.OnFace -> {
        val face = pick.key.face
        when {
            makerOf(face.name) == feature -> roundInput(feature, blend, BodyId(pick.key.body), face.name)
            else -> Input.Face(blend.faces.firstOrNull { FaceName(it.value) in face.origins } ?: FaceReference(face.name.value))
        }
    }
    else -> null
}

/** The input a face [name] blend [feature] made on [body] stands for: the edge it rounds, or the face it was blended round. */
private fun Session.roundInput(feature: FeatureId, blend: FeatureDefinition.Blend, body: BodyId, name: FaceName): Input? {
    val between = name.value.removePrefix("${feature.value}[").removeSuffix("]").split('|').takeIf { it.size == 2 } ?: return null
    val faces = evaluation.bodies[body]?.faces.orEmpty()
    val (a, b) = between.map { side -> faces.firstOrNull { it.name.value == side }?.origins ?: setOf(FaceName(side)) }
    fun on(reference: FaceReference, origins: Set<FaceName>) = FaceName(reference.value) in origins
    return blend.edges.firstOrNull { (on(it.first, a) && on(it.second, b)) || (on(it.first, b) && on(it.second, a)) }?.let(Input::Edge)
        ?: blend.faces.firstOrNull { on(it, a) || on(it, b) }?.let(Input::Face)
        ?: between.sorted().let { (first, second) -> Input.Edge(EdgeReference(FaceReference(first), FaceReference(second))) }
}
