package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterNone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.instancingAssembly
import dittocad.model.evaluation.instancingPart
import dittocad.model.evaluation.partsWithin
import kotlin.math.ceil

/** Places a linked instance of [part] beside it, along X, and selects it with its name open to type. */
fun Session.instancePart(part: PartId) {
    val name = freeName("${document.part(part).name} instance", document.parts.map { it.name })
    val (next, id) = document.instancingPart(part, name, besides(boundsOf(listOf(part))))
    changeDocument(next)
    view.select(Selection.Part(id))
    view.renaming = Selection.Part(id)
}

/** Places a linked instance of [assembly], all it holds, beside it, along X, and selects it with its name open to type. */
fun Session.instanceAssembly(assembly: AssemblyId) {
    val source = document.assembliesById.getValue(assembly)
    val name = freeName("${source.name} instance", document.assemblies.map { it.name })
    val (next, id) = document.instancingAssembly(assembly, name, besides(boundsOf(document.partsWithin(assembly).map { it.id })))
    changeDocument(next)
    view.select(Selection.Assembly(id))
    view.renaming = Selection.Assembly(id)
}

/** The box round [parts] as they stand among the document's parts; null where they make nothing. */
private fun Session.boundsOf(parts: List<PartId>): Aabb? = parts.flatMap { part ->
    val placed = Joining.placementOf(document, part)
    resultOf(part).evaluation.bodies.values.flatMap { body -> body.bounds.corners.map(placed::point) }
}.takeIf { it.isNotEmpty() }?.let(Aabb::of)

/** Along X, a whole number of millimetres, half as far again as [bounds] is wide, so a copy stands apart from it. */
private fun besides(bounds: Aabb?): Transform {
    val wide = bounds?.let { it.maxX - it.minX } ?: 0.0
    return Transform.translation(Vec3(ceil(wide * COPY_SPREAD).coerceAtLeast(1.0), 0.0, 0.0))
}

/**
 * The command placing a linked instance of what is picked beside it, an element, a part or an assembly (owner,
 * 2026-11-16), listed under [category].
 */
internal fun copyAsInstanceCommand(category: String) = Command(
    INSTANCE,
    COPY_AS_INSTANCE,
    category,
    Icons.Outlined.FilterNone,
    forSelection = true,
    // In the menu, not on the bar (owner, 2026-11-18).
    inBar = false,
    available = { workspace -> workspace.front?.let { it.canInstance(it.view.selection) } == true },
) { workspace -> workspace.front?.let { it.instanceOf(it.view.selection) } }

/** Whether [picked], an element of the part being edited, a part or an assembly, can be placed again as an instance, outside a sketch. */
internal fun Session.canInstance(picked: Selection): Boolean = view.sketch.feature == null && when (picked) {
    is Selection.Element -> picked.id in part.elementsById && canInstance(picked.id)
    is Selection.Part -> picked.id in document.partsById
    is Selection.Assembly -> document.partsWithin(picked.id).isNotEmpty()
    // Several things picked, each placed again as it is alone (docs/ux-standards.md, "Every action takes the whole selection").
    is Selection.Rows -> picked.items.size > 1 && picked.items.all(::canInstance)
    else -> false
}

/** Places a linked instance of [picked] beside it, as [canInstance] allows. */
internal fun Session.instanceOf(picked: Selection) = when (picked) {
    is Selection.Element -> instance(picked.id)
    is Selection.Part -> instancePart(picked.id)
    is Selection.Assembly -> instanceAssembly(picked.id)
    is Selection.Rows -> eachPicking(picked.items, ::instanceOf)
    else -> Unit
}

/** The command's title, the same for an element, a part and an assembly. */
val COPY_AS_INSTANCE: String get() = Language.spoken.copyAsInstance()

/** How far apart a new instance stands from what it copies, for that one's width. */
private const val COPY_SPREAD = 1.5
