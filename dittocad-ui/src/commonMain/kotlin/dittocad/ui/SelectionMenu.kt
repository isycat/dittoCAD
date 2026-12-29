package dittocad.ui

/**
 * [actions] on what is picked as its menu lists them, in groups: the tools first, then what it is and what is made of
 * it, then how it is looked at, then where it is sent; Delete stands last, alone. On construction ([construction]), which
 * few tools take, all but Delete are one group, its name first. What no group places keeps its order after the tools.
 */
internal fun menuOrder(actions: List<Command>, construction: Boolean): List<List<Command>> {
    val byId = actions.associateBy { it.id }
    fun named(ids: List<String>) = ids.mapNotNull(byId::get)
    val placed = (TOOLS + ITSELF + LOOKED_AT + SENT + Commands.DELETE).toSet()
    val others = actions.filter { it.id !in placed }
    val last = named(listOf(Commands.DELETE))
    if (construction) {
        val first = named(ON_CONSTRUCTION)
        return listOf(first + (actions - (first + last).toSet()), last)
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

private val ON_CONSTRUCTION = listOf(
    Commands.RENAME,
    SketchCommands.SKETCH_ON,
    MoveCommands.MOVE,
    Commands.CUTTING_PLANE,
    Commands.PLAIN_PLANE,
    Commands.SUPPRESS_FEATURE,
    LOCK,
)
