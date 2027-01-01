package dittocad.ui

import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImageFeature

/**
 * [actions] on what is picked as its menu lists them, in groups: the tools first, then what it is and what is made of
 * it, then how it is looked at, then where it is sent; Delete stands last, alone. On construction or an image, which few
 * tools take, all but Delete are one group, [first] first. What no group places keeps its order after the tools.
 */
internal fun menuOrder(actions: List<Command>, first: List<String>?): List<List<Command>> {
    val byId = actions.associateBy { it.id }
    fun named(ids: List<String>) = ids.mapNotNull(byId::get)
    val placed = (TOOLS + ITSELF + LOOKED_AT + SENT + Commands.DELETE).toSet()
    val others = actions.filter { it.id !in placed }
    val last = named(listOf(Commands.DELETE))
    if (first != null) {
        val leading = named(first)
        return listOf(leading + (actions - (leading + last).toSet()), last)
    }
    return listOf(named(TOOLS) + others, named(ITSELF), named(LOOKED_AT), named(SENT), last)
}

private val TOOLS = listOf(
    MoveCommands.MOVE,
    MoveCommands.ROTATE,
    Commands.PATTERN,
    PATTERN_PARTS,
    Commands.MIRROR,
    MIRROR_PARTS,
    Commands.SHELL,
    Commands.CUT,
)

private val ITSELF = listOf(
    Commands.EDIT_ELEMENT,
    Commands.RENAME,
    PART_MATERIAL,
    MoveCommands.SCALE,
    Commands.DUPLICATE,
    INSTANCE,
    CONVERT,
    Commands.GROUP,
    Commands.UNGROUP,
    Commands.SEPARATE,
    Commands.UNLINK,
    Commands.MAKE_INDEPENDENT,
    Commands.RELINK,
    Commands.SUPPRESS_FEATURE,
    Commands.UNSUPPRESS_FEATURES,
    LOCK,
)

private val LOOKED_AT = listOf(Commands.HIDE, Commands.ISOLATE, Commands.FRAME_SELECTION, Commands.SELECT_FEATURE)

private val SENT = listOf(Commands.OPEN_IMPORTED, Commands.SEND_TO_SLICER, Commands.EXPORT_MESH)

/** What leads the menu of what [definition] makes, where it is one of few tools; null for a volume's or a sketch's. */
internal fun leadingOn(definition: FeatureDefinition?): List<String>? = when (definition) {
    is ConstructionFeature -> ON_CONSTRUCTION
    is ImageFeature -> ON_IMAGE
    else -> null
}

private val ON_IMAGE = listOf(
    Commands.SUPPRESS_FEATURE,
    LOCK,
    Commands.GROUP,
    MoveCommands.MOVE,
    MoveCommands.ROTATE,
    ImageCommands.SCALE_BY_DIMENSION,
    SketchCommands.SKETCH_ON,
    Commands.RENAME,
    Commands.DUPLICATE,
)

private val ON_CONSTRUCTION = listOf(
    Commands.RENAME,
    SketchCommands.SKETCH_ON,
    MoveCommands.MOVE,
    Commands.CUTTING_PLANE,
    Commands.PLAIN_PLANE,
    Commands.SUPPRESS_FEATURE,
    LOCK,
)
