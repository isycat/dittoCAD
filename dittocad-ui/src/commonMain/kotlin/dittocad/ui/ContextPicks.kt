package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.PathReference
import dittocad.model.document.TargetMode
import dittocad.model.document.isOneOf
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene

/**
 * What a feature acts on, as a click in its edit context picks it (report 285): a blend's edges, faces and volumes, an
 * operation's targets, a pattern's or mirror's source, a path's curves, a profile's regions. A click on one adds it, a
 * click on one it has takes it away; a double click takes the whole of what is there (see [wholeAt]).
 */
sealed interface Input {
    data class Edge(val edge: EdgeReference) : Input

    /** An edge and those it runs on into smoothly, as a click picks them with "Select tangent edges" on. */
    data class Edges(val edges: List<EdgeReference>) : Input

    data class Face(val face: FaceReference) : Input

    /** A blend's volume: every edge of it. */
    data class Volume(val body: BodyId) : Input

    /** What a pattern or a mirror repeats: what [feature] made or acted with, or [body] whole where one is named. */
    data class Source(val feature: FeatureId, val body: BodyId? = null) : Input

    /** Every curve joined to [curve], for a path. */
    data class Chain(val curve: SketchCurveKey) : Input

    data class Target(val body: BodyId) : Input

    data class Curve(val curve: SketchCurveKey) : Input

    data class Region(val sketch: FeatureId, val region: String) : Input

    /** A flat face a loft runs through. */
    data class Profile(val face: FaceLink) : Input

    /** Where a solid drawn and swept stands: a flat face or a point clicked with its tool open (SK-06). */
    data class Place(val pick: Pick) : Input
}

/** The feature whose edit context is open, and the input of it a click would add or take away now, lit (report 285). */
class ContextPicking(val feature: FeatureId) {
    var hovered: Input? by mutableStateOf(null)
}

/** What is under the pointer in an edit context: the model's face, edge or vertex, a sketch's curve, a profile's region. */
class Under(val pick: Pick?, val curve: SketchCurveKey? = null, val region: Input.Region? = null) {
    /** Whether anything is under the pointer: a pick on the model, a curve or a region. */
    val holdsAny: Boolean get() = pick != null || curve != null || region != null
}

/**
 * The input of [feature] a click on [under] adds or takes away, or null where it is on nothing [feature] acts on: a
 * curve where it runs along a path, a region of its profile's sketch, else what of the model a blend or an operation
 * takes.
 */
fun Session.inputAt(feature: FeatureId, under: Under): Input? {
    val definition = definitionOf(feature) ?: return null
    val input = pathInputAt(feature, under)
        ?: under.region?.takeIf { definition.takesProfiles && sketchShown(it.sketch) }
        ?: (definition as? BlendFeature)?.let { blendInputAt(feature, it, under.pick) }
        ?: (definition as? LoftFeature)?.let { loftFaceAt(feature, it, under.pick) }
        ?: placeInputAt(feature, definition, under.pick)
        ?: faceInputAt(definition, under.pick)
        ?: repeatInputAt(feature, definition, under.pick)
        ?: definition.targets?.let { targetAt(under.pick) }
    return acyclic(feature, input)
}

private fun Session.pathInputAt(feature: FeatureId, under: Under): Input? =
    under.curve?.takeIf { pathOf(feature) != null }?.let(Input::Curve)
        ?: (under.pick as? Pick.OnEdge)?.key?.takeIf { key -> takesEdges(feature) && key.faces.none { makerOf(it) == feature } }
            ?.let(::pickedEdgeReference)?.let(Input::Edge)

/**
 * The input of [feature] a click on one of its handles adds or takes away: an edge or a face on the model right under
 * it, as a fillet's arrow stands on the edges it picks (report 345); never a region of its sketch, a curve, a copy or a
 * volume beneath, which a tap on the handle leaves to the handle, to open its size for typing.
 */
fun Session.inputUnderHandle(feature: FeatureId, under: Under): Input? {
    val definition = definitionOf(feature) ?: return null
    val onModel = (definition as? BlendFeature)?.let { blendInputAt(feature, it, under.pick) } ?: faceInputAt(definition, under.pick)
    return acyclic(feature, onModel)
}

/** Whether [feature] acts on [input] now. */
fun Session.has(feature: FeatureId, input: Input): Boolean {
    val definition = definitionOf(feature)
    return when (input) {
        is Input.Edge -> {
            val edges = (definition?.pathRead as? PathReference.Edges)?.edges ?: (definition as? BlendFeature)?.edgesNamed.orEmpty()
            input.edge in edges
        }
        is Input.Edges -> (definition as? BlendFeature)?.edgesNamed.orEmpty().containsAll(input.edges)
        is Input.Face -> definition?.let(::facesOf).orEmpty().contains(input.face)
        is Input.Volume -> (definition as? BlendFeature)?.bodies.orEmpty().contains(input.body)
        is Input.Source -> definition?.let(::sourceOf) == input
        is Input.Chain, is Input.Place -> false
        is Input.Target -> input.body in evaluation.targetsOf(feature)?.targets.orEmpty()
        is Input.Curve -> (pathOf(feature) as? PathReference.Curves)?.let {
            it.sketch == input.curve.sketch &&
                input.curve.curve in it.curves
        } ==
            true
        is Input.Region -> definition != null && input.region in sweptRegions(definition, input.sketch)
        is Input.Profile -> (definition as? LoftFeature)?.faceLinksRead.orEmpty().contains(input.face)
    }
}

/**
 * Adds [input] to what [feature] acts on, or takes it away where it has it, as one change. A blend's last edge, face or
 * volume, and a loft's profiles, can be taken out: nothing picked is a state the tool passes through (owner, 2026-11-20). A profile's last
 * region or a path's last curve stays.
 */
fun Session.toggleInput(feature: FeatureId, input: Input) {
    val on = has(feature, input)
    when {
        input is Input.Curve -> pickCurve(feature, input.curve, adding = true, joined = false)
        input is Input.Edge && takesEdges(feature) -> pickEdge(feature, input.edge, adding = true)
        input is Input.Chain -> pickCurve(feature, input.curve, adding = true, joined = true)
        input is Input.Place -> placeAt(feature, input.pick)
        else -> update(feature) { current -> withInput(current.definition, input, on)?.let { current.copy(definition = it) } ?: current }
    }
}

/**
 * [definition] with [input] added, or taken away where [on]; null where the definition holds no such input, as a path's
 * curves, which are picked as a path is.
 */
internal fun Session.withInput(definition: FeatureDefinition, input: Input, on: Boolean): FeatureDefinition? = when (input) {
    is Input.Edge, is Input.Edges, is Input.Volume -> (definition as? BlendFeature)?.let { toggled(it, input, on) }
    is Input.Face -> (definition as? BlendFeature)?.let { toggled(it, input, on) } ?: withFace(definition, input.face, on)
    is Input.Target -> definition.targets?.let { definition.withTargets(toggled(it, input.body, on)) }
    is Input.Region -> (definition as? LoftFeature)?.let { withLoftRegion(it, input.sketch, input.region) }
        ?: profileOf(definition)?.let { profile -> withProfile(definition, toggled(profile, input, on)) }
    is Input.Profile -> (definition as? LoftFeature)?.let { withLoftFace(it, input, on) }
    is Input.Source -> withSource(definition, input)
    is Input.Curve, is Input.Chain, is Input.Place -> null
}

/**
 * The faces shown that stand for what the feature whose edit context is open acts on, marked as picked faces are: an
 * operation's targets, a blend's, shell's or draft's faces, a blend's volumes and those it made, a repeat's source.
 */
fun Session.contextFaces(): List<FaceKey> {
    // Asked each time the viewport composes, as on each frame of a turn: worked out once for the scene, the part, its
    // evaluation and the context as they are.
    val key = listOf(view.shown, part, evaluation, view.inContext)
    view.contextLast?.takeIf { it.first == key }?.let { return it.second }
    return contextFacesOf().also { view.contextLast = key to it }
}

private fun Session.contextFacesOf(): List<FaceKey> {
    val feature = view.inContext?.feature ?: return emptyList()
    val definition = definitionOf(feature)
    val targets = definition?.targets?.let { evaluation.targetsOf(feature)?.targets.orEmpty().map { it.value }.toSet() }.orEmpty()
    val blend = definition as? BlendFeature
    val faces = definition?.let(::facesOf).orEmpty().map { FaceName(it.value) }
    val volumes = blend?.bodies.orEmpty().map { it.value }.toSet()
    val source = definition?.let(::sourceOf)
    // A blend's own faces from the scene's index of makers, which reads only the meshes new to the scene: each step of
    // its edit read every face's maker from its name (MiniSB, 2.5 MB over a chamfer's drag).
    val made = blend?.let { MadeFaces.of(view.shown).of(feature).map { it.key } }.orEmpty()
    // The part edited's own bodies' faces alone, asked body by body, and of each body once however many steps leave it as
    // it was: another part's are none of its features'.
    val shown = view.shown
    val acted = view.contextKept.of(shown, listOf(targets, volumes, faces, source)) { body ->
        val whole = body.id in targets || body.id in volumes
        body.mesh.faces.facesThat { face ->
            whole || faces.any { it in face.origins } || (source != null && isOf(source, FaceKey(body.id, face)))
        }
    }
    return if (made.isEmpty()) acted else shown.inOrder(acted + made)
}

/** The places among these meshes of those of the faces that [holds] is true of. */
internal inline fun List<FaceMesh>.facesThat(holds: (Face) -> Boolean): IntArray {
    val places = ArrayList<Int>()
    forEachIndexed { at, mesh -> if (holds(mesh.face)) places += at }
    return places.toIntArray()
}

/** [faces] of this scene, each once, in its order. */
private fun Scene.inOrder(faces: List<FaceKey>): List<FaceKey> =
    faces.mapTo(ArrayList(faces.size)) { idOf(it) }.distinct().sorted().mapNotNull(::keyOf)

/** [feature]'s definition, where the part has it. */
internal fun Session.definitionOf(feature: FeatureId) = part.featureOrNull(feature)?.definition

private fun toggled(blend: BlendFeature, input: Input, on: Boolean): BlendFeature {
    val next = when (input) {
        // An edge taken out of a chain leaves the chain no longer whole: its other edges are kept, each alone.
        is Input.Edge -> if (on) {
            val (broken, kept) = blend.chains.partition { input.edge in it.edges }
            blend.copy(edges = (blend.edges + broken.flatMap { it.edges }).distinct() - input.edge, chains = kept)
        } else {
            blend.copy(edges = blend.edges + input.edge)
        }
        is Input.Edges -> if (on) {
            input.edges.fold(blend) { made, edge -> toggled(made, Input.Edge(edge), on = true) }
        } else {
            blend.copy(edges = (blend.edges + (input.edges - blend.edgesNamed.toSet())).distinct())
        }
        is Input.Face -> blend.copy(faces = if (on) blend.faces - input.face else blend.faces + input.face)
        is Input.Volume -> blend.copy(bodies = if (on) blend.bodies - input.body else blend.bodies + input.body)
        else -> blend
    }
    // The last taken out leaves it acting on nothing, which is fine while it is open: it makes nothing until picked
    // again (owner, 2026-11-20). Applied so, it is not made (applyOperation).
    return next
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

/**
 * What of blend [feature], [blend], [pick] is on: an edge, a face, or a face the blend made, which stands for the edge
 * it rounds, or the face that edge was blended round; a corner the blend made stands for nothing.
 */
private fun Session.blendInputAt(feature: FeatureId, blend: BlendFeature, pick: Pick?): Input? = when (pick) {
    // An edge along a round the blend made stands for what the round blends, as the round does: the blend never names
    // its own faces.
    is Pick.OnEdge -> pick.key.faces.firstOrNull { makerOf(it) == feature }?.let { roundInput(feature, blend, BodyId(pick.key.body), it) }
        ?: edgeInput(feature, blend, pick.key)
    is Pick.OnFace -> {
        val face = pick.key
        when {
            makerOf(face.name) == feature -> roundInput(feature, blend, BodyId(pick.key.body), face.name)
            else -> Input.Face(blend.faces.firstOrNull { FaceName(it.value) in face.origins } ?: FaceReference(face.name.value))
        }
    }
    else -> null
}

/** What a click on [key] adds to or takes from blend [feature]: the edge, or with "Select tangent edges" on, its run. */
private fun Session.edgeInput(feature: FeatureId, blend: BlendFeature, key: EdgeKey): Input? {
    val run = edgesClicked(key, feature).mapNotNull { pickedEdgeReference(it) }
    if (run.size > 1) return Input.Edges(run)
    return run.singleOrNull()?.let { edge -> blend.edgesNamed.firstOrNull { it.isOneOf(edge) } ?: edge }?.let(Input::Edge)
}

/** The input a face [name] blend [feature] made on [body] stands for: the edge it rounds, or the face it was blended round. */
private fun Session.roundInput(feature: FeatureId, blend: BlendFeature, body: BodyId, name: FaceName): Input? {
    val between = name.value.removePrefix("${feature.value}[").removeSuffix("]").split('|').takeIf { it.size == 2 } ?: return null
    val faces = evaluation.bodies[body]?.solid
    val (a, b) = between.map { side -> faces?.faceOfName(FaceName(side))?.origins ?: setOf(FaceName(side)) }
    fun on(reference: FaceReference, origins: Set<FaceName>) = FaceName(reference.value) in origins
    return blend.edgesNamed.firstOrNull { (on(it.first, a) && on(it.second, b)) || (on(it.first, b) && on(it.second, a)) }?.let(Input::Edge)
        ?: blend.faces.firstOrNull { on(it, a) || on(it, b) }?.let(Input::Face)
        ?: between.sorted().let { (first, second) -> Input.Edge(EdgeReference(FaceReference(first), FaceReference(second))) }
}
