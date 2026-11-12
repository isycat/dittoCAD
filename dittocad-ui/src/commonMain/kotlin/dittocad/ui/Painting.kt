package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.BodyColours
import dittocad.model.evaluation.Evaluation
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody

/**
 * The colours the view draws [part]'s volumes in, as [evaluation] made them. A volume in a group, an element of the part
 * with all that is within it, takes the group's colour, one for the whole group as for one solid; only what the user
 * repainted, the volume or its faces, keeps its own. A volume of the part itself is drawn in the colours the user or its
 * file gave it, or else one of its own. The colours go round [palette] from [start], one for each group and each volume
 * of the part itself, in the order the volumes come.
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
        part.features.mapNotNull { feature -> feature.element?.let { feature.id to outermostOf(it) } }.toMap()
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

    /** The colours [body] is drawn in: its own and its faces'. */
    fun coloursOf(body: BodyId): Pair<Rgb, Map<FaceName, Rgb>> {
        val chosen: BodyColours? = if (groupOf(body) != null) evaluation.repainted[body] else evaluation.colours[body]
        return (chosen?.body?.let(::rgbOf) ?: paletteOf(body)) to chosen?.faces.orEmpty().mapValues { rgbOf(it.value) }
    }

    /** The palette's colour for [body]: its group's, or its own where it is in none. */
    fun paletteOf(body: BodyId): Rgb = palette[slots[body] ?: (start % palette.size)]

    /** [body], made with [id], as the view draws it with [mesh]. */
    fun sceneBody(id: BodyId, body: Body, mesh: BodyMesh): SceneBody {
        val (colour, faces) = coloursOf(id)
        return SceneBody(id.value, body, mesh, colour, faces)
    }

    private fun rgbOf(colour: Colour) = Rgb(colour.red, colour.green, colour.blue)
}
