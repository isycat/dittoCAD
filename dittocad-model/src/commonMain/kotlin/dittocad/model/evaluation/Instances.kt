package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.InstanceFeature
import dittocad.model.document.Part
import dittocad.model.document.adding
import dittocad.model.document.renumbered

/**
 * The part with element [element] given a linked instance of it, named [name], beside it, moved [origin] from it; and
 * the instance's id. It follows every edit of the element, and is unlinked into a copy of its own.
 */
fun Part.instancing(element: ElementId, name: String, origin: List<String>): Pair<Part, FeatureId> =
    adding(name, InstanceFeature(element, origin), element = element(element).parent)

/**
 * The volumes element [definition] names made, as its own features made them in [made], turned about X, Y and Z in turn
 * through the element's origin, where [placed] says it stands, and moved by the instance's origin, its numbers read by
 * [measures]: each under a body of instance [id]'s own, its faces named after the instance, then as the
 * element's own are, so an edit made on it finds the original. An element gone or making nothing is refused.
 */
internal fun Part.instanceOf(
    definition: InstanceFeature,
    id: FeatureId,
    made: (ElementId) -> Map<BodyId, Body>?,
    placed: (ElementId?) -> Vec3,
    measures: Measures,
): List<Pair<BodyId, Body>> {
    val element = elementsById[definition.element]
        ?: measures.refuse(
            Problem("the element it is an instance of is not there", remedy = "delete the instance, or bring the element back"),
        )
    val volumes = made(element.id).orEmpty().ifEmpty {
        measures.refuse(Problem("the element \"${element.name}\" makes no volume to place again", remedy = "give the element a volume"))
    }
    val centre = placed(element.id)
    val (x, y, z) = definition.origin.zip(AXIS_NAMES) { expression, axis -> measures.length(expression, "origin $axis") }
    val turned = definition.angles.zip(listOf(Vec3.X, Vec3.Y, Vec3.Z)).zip(AXIS_NAMES) { (expression, axis), name ->
        Transform.rotation(axis, measures.angle(expression, "angle about $name"), centre)
    }.reduce { first, then -> then after first }
    val place = Transform.translation(Vec3(x, y, z)) after turned
    return volumes.entries.sortedBy { it.key }.map { (body, volume) ->
        BodyId.of(id, body.value) to volume.transformed(place).renamed { FaceName("${id.value}.${it.value}") }
    }
}

private val AXIS_NAMES = listOf("x", "y", "z")

/** Why instance [instance] cannot be unlinked; null where it can. */
fun Part.whyNotUnlinkable(instance: FeatureId): String? {
    val definition = featureOrNull(instance)?.definition as? InstanceFeature ?: return "it is not an instance"
    if (definition.element !in elementsById) return "the element it is an instance of is not there"
    // An element stands at an origin and turns no way, so the copy of a turned one would stand otherwise than it.
    return "it is turned, and an element cannot be turned yet".takeUnless { definition.angles.all(::isNoTurn) }
}

/**
 * The part with instance [instance] unlinked: in its place, a
 * copy of its element and all the element holds, features and elements, each with an id of its own, standing where
 * the instance stood and named as it was; what the copies name of each other names the copies. The copy no longer
 * follows the element. Returns the part and the copy's element, or null where [whyNotUnlinkable] says why not.
 */
fun Part.unlinkingInstance(instance: FeatureId): Pair<Part, ElementId>? {
    if (whyNotUnlinkable(instance) != null) return null
    val placed = feature(instance)
    val definition = placed.definition as InstanceFeature
    val source = element(definition.element)
    val inside = within(source.id)
    val (copies, ids) = renumbered(
        Part(elements = elements.filter { it.id in inside }, features = features.filter { it.element in inside }),
    )
    val top = ElementId(ids.getValue(source.id.value))
    // Where the element stands in the part, less where the instance's own scope does, then as far again as it is moved.
    val standing = plus(originOf(source.id), definition.origin)
    val origin = minus(standing, placed.element?.let(::originOf) ?: NOWHERE)
    val placedCopies = copies.copy(
        elements = copies.elements.map {
            if (it.id == top) it.copy(name = placed.name, parent = placed.element, priority = placed.priority, origin = origin) else it
        },
    )
    // What named the instance's faces and volumes names the copies' now.
    val renames = ids.filterKeys { it.startsWith(FEATURE) }.flatMap { (old, new) ->
        listOf("${instance.value}.$old" to new, "${instance.value}/$old" to new)
    }
    val rename = { text: String ->
        renames.fold(text) { written, (old, new) -> written.replace(Regex("${Regex.escape(old)}(?![0-9])"), new) }
    }
    val without = copy(
        features = features.filterNot {
            it.id == instance
        }.map { it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename)) },
    )
    return without.adding(placedCopies) to top
}

/** Where element [element] stands from the part's origin: its origin and those of the elements holding it, summed. */
private fun Part.originOf(element: ElementId): List<String> =
    (listOf(element) + ancestors(element)).map { element(it).origin }.reduce { sum, origin -> plus(origin, sum) }

/** [point] less [by], as written expressions; nothing taken away leaves it as written. */
private fun minus(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
    when {
        isNothing(b) -> a
        isNothing(a) -> "-($b)"
        else -> "$a - ($b)"
    }
}

/** Whether [angle] is written as no turn. */
private fun isNoTurn(angle: String): Boolean = angle.trim().let { it == "0 deg" || it == "0" || it == "0deg" || it == "0 rad" }

private val NOWHERE = listOf("0 mm", "0 mm", "0 mm")

private const val FEATURE = "F"
