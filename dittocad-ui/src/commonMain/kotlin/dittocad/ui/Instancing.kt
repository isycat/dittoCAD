package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterNone
import dittocad.kernel.math.Aabb
import dittocad.model.document.ElementId
import dittocad.model.evaluation.instancing
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.unlinkingInstance
import dittocad.model.evaluation.whyNotUnlinkable
import kotlin.math.ceil

/**
 * Places a linked instance of [element] beside it, along X, a whole number of millimetres on, half as far again as the
 * element is wide, so the two stand apart, and selects it with its name open to type, as a new thing opens. It is an element as its source is, linked
 * to it, and follows every edit of it.
 */
fun Session.instance(element: ElementId) {
    val bounds = evaluation.elementBodies[element]?.values?.map { it.bounds }?.reduceOrNull(Aabb::union) ?: return
    val spacing = ceil((bounds.max.x - bounds.min.x) * INSTANCE_SPREAD).toLong().coerceAtLeast(1)
    val name = freeName("${part.element(element).name} instance", part.elements.map { it.name })
    val (next, id) = part.instancing(part.sourceOf(element), name, listOf("$spacing mm", "0 mm", "0 mm"))
    change(next)
    view.select(Selection.Element(id))
    view.renaming = Selection.Element(id)
}

/** Whether [element] makes a volume an instance of it can place again. */
fun Session.canInstance(element: ElementId): Boolean = evaluation.elementBodies[element].orEmpty().isNotEmpty()

/** Whether [element] is a linked instance of another. */
fun Session.isInstance(element: ElementId): Boolean = part.elementsById[element]?.link != null

/** Whether instance [element] can be unlinked into a copy of its own. */
fun Session.canUnlinkInstance(element: ElementId): Boolean = isInstance(element) && part.whyNotUnlinkable(element) == null

/** Unlinks instance [element]: it comes to hold a copy of all its source holds, and stays selected. */
fun Session.unlinkInstance(element: ElementId) {
    change(part.unlinkingInstance(element) ?: return)
    view.select(Selection.Element(element))
}

/** Turns instance [element] through its origin by [angles], about X, then Y, then Z. */
fun Session.turnInstance(element: ElementId, angles: List<String>) = change(
    part.copy(elements = part.elements.map { if (it.id == element) it.copy(link = it.link?.copy(angles = angles)) else it }),
)

/** Adds together every volume [element] makes wherever they meet, its Combine children, or keeps each apart. */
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
