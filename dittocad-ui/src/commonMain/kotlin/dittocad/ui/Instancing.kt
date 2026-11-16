package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterNone
import dittocad.kernel.math.Aabb
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.InstanceFeature
import dittocad.model.evaluation.instancing
import dittocad.model.evaluation.unlinkingInstance
import dittocad.model.evaluation.whyNotUnlinkable
import kotlin.math.ceil

/**
 * Places a linked instance of [element] beside it, along X, a whole number of millimetres on, half as far again as the
 * element is wide, so the two stand apart, and selects it with its place open to type. It follows every edit of the element.
 */
fun Session.instance(element: ElementId) {
    val bounds = evaluation.elementBodies[element]?.values?.map { it.bounds }?.reduceOrNull(Aabb::union) ?: return
    val spacing = ceil((bounds.max.x - bounds.min.x) * INSTANCE_SPREAD).toLong().coerceAtLeast(1)
    val name = freeName("${part.element(element).name} instance", part.features.map { it.name })
    val (next, id) = part.instancing(element, name, listOf("$spacing mm", "0 mm", "0 mm"))
    change(next)
    made(id)
}

/** Whether [element] makes a volume an instance of it can place again. */
fun Session.canInstance(element: ElementId): Boolean = evaluation.elementBodies[element].orEmpty().isNotEmpty()

/** Whether [feature] is a linked instance. */
fun Session.isInstance(feature: FeatureId): Boolean = part.featureOrNull(feature)?.definition is InstanceFeature

/** Whether instance [feature] can be unlinked into a copy of its own. */
fun Session.canUnlinkInstance(feature: FeatureId): Boolean = isInstance(feature) && part.whyNotUnlinkable(feature) == null

/** Unlinks instance [feature]: a copy of its element, with all it holds, stands in its place, and is selected. */
fun Session.unlinkInstance(feature: FeatureId) {
    val (next, copy) = part.unlinkingInstance(feature) ?: return
    change(next)
    view.select(Selection.Element(copy))
}

/** Adds together every volume [element] makes wherever they meet, its Add all, or keeps each apart. */
fun Session.setJoined(element: ElementId, joined: Boolean) =
    change(part.copy(elements = part.elements.map { if (it.id == element) it.copy(joined = joined) else it }))

/** The command placing a linked instance of the element picked, beside it, listed under [category]. */
internal fun instanceCommand(category: String) = Command(
    INSTANCE,
    "Instance",
    category,
    Icons.Outlined.FilterNone,
    forSelection = true,
    available = { workspace -> workspace.front?.let(Session::instanceable) == true },
) { workspace -> workspace.front?.let { session -> session.pickedElement()?.let(session::instance) } }

/** Whether the element picked, outside a sketch, can be instanced. */
private fun Session.instanceable(): Boolean = view.sketch.feature == null && pickedElement()?.let(::canInstance) == true

private fun Session.pickedElement(): ElementId? = (view.selection as? Selection.Element)?.id

/** The id of the command placing an instance. */
const val INSTANCE = "element.instance"

/** How far apart a new instance stands from its element, for the element's width. */
private const val INSTANCE_SPREAD = 1.5
