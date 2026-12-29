package dittocad.ui

/**
 * The sketch tools drawn more than one way, each with a hold menu of its ways (docs/ux-standards.md §3, report 503):
 * a rectangle from two corners or about its centre, a regular polygon, a circle by its centre, from two points across it or three on
 * it, an arc by its centre, from three points or on from a curve's end; a curve trimmed, split or extended; a corner
 * rounded or cut off. A tap takes the tool's first way;
 * a hold opens the menu.
 */
object SketchWays {
    private val FAMILIES = listOf(
        listOf(SketchTool.RECTANGLE, SketchTool.CENTRE_RECTANGLE, SketchTool.POLYGON),
        listOf(SketchTool.CIRCLE, SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS),
        listOf(SketchTool.ARC, SketchTool.ARC_3_POINTS, SketchTool.TANGENT_ARC),
        listOf(SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND),
        listOf(SketchTool.FILLET, SketchTool.CHAMFER),
    )

    private val MENUS by spoken { menus() }

    private fun menus() = FAMILIES.associate { family ->
        family.first() to HoldTool(
            SketchCommands.toolCommand(family.first()),
            family.map { tool ->
                Way(SketchCommands.toolCommand(tool), checkNotNull(tool.way), SKETCH_BASE) { null }.apply {
                    usable = { it.front?.view?.sketch?.feature != null }
                }
            },
        )
    }

    /** Every sketch tool's hold menu. */
    val ALL: List<HoldTool> by spoken { MENUS.values.toList() }

    /** The hold menu of [tool], the first way of its family, where it has one. */
    fun of(tool: SketchTool): HoldTool? = MENUS[tool]

    /** The tools [menu]'s ways take. */
    fun tools(menu: HoldTool): List<SketchTool> = SketchTool.entries.filter { tool ->
        menu.ways.any {
            it.id ==
                SketchCommands.toolCommand(tool)
        }
    }
}

private const val SKETCH_BASE = "sketch"
