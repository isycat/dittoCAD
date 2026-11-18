package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.evaluation.BodyMaterials
import dittocad.model.evaluation.Evaluation
import dittocad.viewport.Finish
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody

/**
 * What the view draws [part]'s volumes as, as [evaluation] made them. A volume in a group, an element of the part with
 * all that is within it, takes the group's colour, one for the whole group as for one solid; only what was painted,
 * by the user or by the file it was read from, keeps its own material (reports 350 and 482). A volume of the part
 * itself is drawn as the material the user gave it or in the colours its file did, or else in a colour of its own.
 * The colours go round [palette] from [start], one for each group and each volume of the part itself, in the order
 * the volumes come.
 */
internal class Painting(part: Part, private val evaluation: Evaluation, private val start: Int, private val palette: List<Rgb>) {
    // The group each feature in one stands in: the outermost element holding it.
    private val groupOf: Map<FeatureId, ElementId> = run {
        if (part.elements.isEmpty()) return@run emptyMap()
        val parentOf = part.elements.associate { it.id to it.parent }
        val outermost = HashMap<ElementId, ElementId>()
        fun outermostOf(element: ElementId): ElementId = outermost.getOrPut(element) {
            generateSequence(element) { parentOf[it] }.take(parentOf.size + 1).last()
        }
        part.features.mapNotNull { feature -> feature.element?.let { feature.id to outermostOf(it) } }.toMap() +
            // An instance's volumes are named for it, as a feature's are for the feature.
            part.elements.filter { it.link != null }.associate { FeatureId(it.id.value) to outermostOf(it.id) }
    }

    private val slots: Map<BodyId, Int> = run {
        val keys = HashMap<Any, Int>()
        evaluation.bodies.keys.associateWith { id -> keys.getOrPut(groupOf(id) ?: id) { keys.size } }.mapValues { (_, slot) ->
            (start + slot) % palette.size
        }
    }

    /**
     * The group [body] is drawn in the colour of, or null where it stands in the part itself. A piece a cutting plane
     * left is in the group of what it came from.
     */
    fun groupOf(body: BodyId): ElementId? {
        if (groupOf.isEmpty()) return null
        val source = generateSequence(body) { evaluation.derived[it]?.from }.take(evaluation.derived.size + 1).last()
        return groupOf[source.creator]
    }

    /** What the user or its file made [body] look like, where either did: the user's over the file's. */
    private fun chosenFor(body: BodyId): BodyMaterials? = evaluation.materials[body]

    /** The material [body] is drawn as, where the user or its file gave it one: its own, never its faces'. */
    fun materialOf(body: BodyId): Material? = chosenFor(body)?.body

    /** The palette's colour for [body]: its group's, or its own where it is in none. */
    fun paletteOf(body: BodyId): Rgb = palette[slots[body] ?: (start % palette.size)]

    /** The part's own colour: what its volumes are drawn in outside its editing context (owner report 511). */
    val partColour: Rgb get() = palette[start % palette.size]

    /**
     * [shown], one of the part's volumes, as it is drawn outside the part's editing context: in the part's own colour
     * ([partColour]), but where the user or its file gave it a material of its own, and with its faces' own colours kept
     * (report 511).
     */
    fun outsideContext(shown: SceneBody): SceneBody = if (materialOf(BodyId(shown.id)) != null || shown.color == partColour) {
        shown
    } else {
        SceneBody(shown.id, shown.body, shown.mesh, partColour, shown.faceColors, shown.finish, shown.faceFinishes)
    }

    /** [body], made with [id], as the view draws it with [mesh]. */
    fun sceneBody(id: BodyId, body: Body, mesh: BodyMesh): SceneBody {
        val chosen = chosenFor(id) ?: return SceneBody(id.value, body, mesh, paletteOf(id))
        return SceneBody(
            id.value,
            body,
            mesh,
            chosen.body?.let { rgbOf(it.base) } ?: paletteOf(id),
            chosen.faces.mapValues { rgbOf(it.value.base) },
            chosen.body?.finish() ?: Finish.PLAIN,
            chosen.faces.mapValues { it.value.finish() },
        )
    }

    private fun rgbOf(colour: Colour) = Rgb(colour.red, colour.green, colour.blue)

    /** How this material answers light, as the view draws it: the plain finish where it is a colour alone. */
    private fun Material.finish(): Finish = if (this == Material(base)) {
        Finish.PLAIN
    } else {
        Finish(metallic.coerceIn(0.0, 1.0), roughness.coerceIn(0.0, 1.0), rgbOf(emissive), opacity.coerceIn(0.0, 1.0))
    }
}
