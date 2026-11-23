package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf

/** Where on the model an element is at work: the [faces] there that it reads or changes, else one point [at] it. */
internal class Work(val faces: Set<FaceName> = emptySet(), val at: List<Vec3> = emptyList())

/** Where each element was found at work, kept while the evaluation and the scene it was found in are the ones there. */
internal class Works {
    private var evaluation: Any? = null
    private var scene: Any? = null
    private val found = HashMap<FeatureId, Work?>()

    /** How many times an element's work was looked for on the model, over the session's life: what asking costs, counted. */
    var searches = 0
        private set

    fun of(evaluation: Any, scene: Any, feature: FeatureId, find: () -> Work?): Work? {
        if (evaluation !== this.evaluation || scene !== this.scene) {
            found.clear()
            this.evaluation = evaluation
            this.scene = scene
        }
        if (feature !in found) {
            searches++
            found[feature] = find()
        }
        return found[feature]
    }
}

/**
 * Where [feature] is at work on the model, for a problem that names no place of its own (a loop, a size that has no
 * value, a volume it lists that is gone, a row that cannot go where it was put): the faces it made or changes, else
 * those it reads, as far as they are there; else the middle of a volume it names, or of the one that made a face it
 * reads; else the sketch it sweeps; else where it is drawn. Null where none of that is on the model. Looked for once
 * for each evaluation and scene, however often it is asked.
 */
internal fun Session.workOf(feature: Feature): Work? = works.of(evaluation, view.shown, feature.id) {
    val definition = feature.definition
    val made = highlightedFaces(this, Selection.Feature(feature.id))
    val read = (definition.facesRead + definition.facesMoved).mapTo(HashSet()) { FaceName(it.value) }
    val there = made.ifEmpty {
        if (read.isEmpty()) {
            emptyList()
        } else {
            view.shown.faces.filter { key -> !ofAnotherPart(key.body) && key.face.origins.any { it in read } }
        }
    }
    if (there.isNotEmpty()) return@of Work(faces = there.mapTo(HashSet()) { it.face.name })
    val volume = volumesOf(definition, read).firstNotNullOfOrNull { evaluation.bodies[it] }
    val at = volume?.bounds?.center
        ?: definition.sketchesRead.firstNotNullOfOrNull { evaluation.sketches[it] }?.frame?.origin
        ?: drawnAt(feature)
    at?.let { Work(at = listOf(it)) }
}

/** The volumes [definition] names, there or not: those it changes whole, repeats or lists, then the makers' of the faces it [read]. */
private fun Session.volumesOf(definition: FeatureDefinition, read: Set<FaceName>): List<BodyId> {
    val repeated = definition.repeated?.let { source -> evaluation.bodies.keys.filter { it.creator == source } }.orEmpty()
    val makers = read.map { makerOf(it) }.distinct().flatMap { maker -> evaluation.bodies.keys.filter { it.creator == maker } }
    return definition.bodiesRead + listOfNotNull(definition.repeatedBody) + repeated + definition.targets?.include.orEmpty() + makers
}

/** Where [feature] draws what it makes, an extrusion's rectangle or circle or a script's zero, as far as that has a value. */
private fun Session.drawnAt(feature: Feature): Vec3? {
    val origin = when (val definition = feature.definition) {
        // What sweeps a sketch stands where the sketch does, not at an origin of its own.
        is ExtrudeFeature -> definition.origin.takeIf { definition.profile !is ProfileDefinition.Sketched } ?: return null
        is CodeFeature -> definition.origin
        else -> return null
    }
    val values = evaluation.parameters.inScope
    val (x, y, z) = origin.map { lengthOf(it, values) ?: return null }
    return evaluation.frameOf(feature.element).point(Vec3(x, y, z))
}
