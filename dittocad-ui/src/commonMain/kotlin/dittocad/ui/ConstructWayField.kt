package dittocad.ui

import androidx.compose.runtime.Composable

/** Marks the construction tool's method field. */
const val CONSTRUCT_WAY = "construct-way"

/** The row of the way field that leaves the way to what is picked. */
val AUTOMATIC_WAY: String get() = Language.spoken.automatic()

/**
 * The method of the construction tool open (docs/ux-standards.md §3): a field that lists every method of its tool, whose
 * letters choose them in the tool as a click on the row does, and Automatic first, the method inferred from what is
 * picked, named beside it once the picks place something.
 */
@Composable
internal fun ConstructWayField(session: Session, tool: ConstructTool) {
    val automatic = tool.shown?.takeIf { tool.chosen == null }?.let { "$AUTOMATIC_WAY: ${it.title}" } ?: AUTOMATIC_WAY
    ListChoice(Language.spoken.method(), listOf<Way?>(null) + tool.tool.ways, tool.chosen, {
        it?.title ?: automatic
    }, tag = CONSTRUCT_WAY) {
        session.chooseWay(it)
    }
}
