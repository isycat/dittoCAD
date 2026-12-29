package dittocad.ui

/**
 * A tool chosen before what it works on is picked (report 641): it opens, says what it waits for, and takes each click
 * on the model as a pick, added or taken out, in any order; as soon as the picks are enough it runs, opening its own
 * operation as it would have from a selection. Escape or Cancel closes it and picks again what was picked [before]
 * (docs/ux-standards.md §11).
 */
class WaitingTool(
    val command: Command,
    val needs: String,
    val before: Selection,
    internal val ready: () -> Boolean,
    internal val run: () -> Unit,
)

/**
 * Each tool that declares the picks it works on ([ToolInput.Picks]) waits for them when chosen with nothing it can work
 * on picked. Every one is offered whatever is picked, nothing included, and none is greyed out for want of a pick.
 */
internal object WaitingTools {
    /**
     * [command] made to open and wait for its picks where what is picked is not enough: available in any part with no
     * sketch or tool open, offered beside the selection only where the selection is enough for it.
     */
    fun waiting(command: Command): Command {
        val needs = command.picks?.takeIf { it.waits }?.about ?: return command
        return Command(
            command.id,
            command.title,
            command.category,
            command.icon,
            forSelection = command.forSelection,
            available = { command.available(it) || it.front?.opensWaiting() == true },
            looks = command.looks,
            inBar = command.inBar,
            offeredAs = command.offeredAs,
            offeredFor = { command.available(it) && command.offeredFor(it) },
            onPicks = command.available,
            needs = command.needs,
            inputs = command.inputs,
            makes = command.makes,
        ) { workspace ->
            if (command.available(workspace)) {
                command.run(workspace)
            } else {
                workspace.front?.openWaiting(command, needs, { command.available(workspace) }) { command.run(workspace) }
            }
        }
    }
}

/** Whether a tool can open here to wait for its picks: in a part, no sketch and no tool open. */
private fun Session.opensWaiting(): Boolean = view.sketch.feature == null && !inTool

/** Opens [command] waiting for its picks, what was picked put down, as none of it is enough for it. */
internal fun Session.openWaiting(command: Command, needs: String, ready: () -> Boolean, run: () -> Unit) {
    if (!opensWaiting()) return
    val before = view.waiting?.before ?: view.selection
    view.waiting = WaitingTool(command, needs, before, ready, run)
    view.select(Selection.Empty)
}

/** Runs the tool waiting once what is picked is enough for it, which opens its own operation on them. */
internal fun Session.waitingPicked() {
    val tool = view.waiting ?: return
    if (!tool.ready()) return
    view.waiting = null
    tool.run()
    if (tool.command.id in SketchCommands.SWEEPS) openMadeAsTool()
    if (tool.command.id == SketchCommands.EXTRUDE) holdFromStart()
}

/** Closes the tool waiting, nothing made, and picks again what was picked as it opened. */
internal fun Session.cancelWaiting() {
    val tool = view.waiting ?: return
    view.waiting = null
    view.select(tool.before)
}

/**
 * What a click on [row] picks: with a tool waiting that has some of its profiles, the sketch added to them, or taken out
 * where it is picked, as a face clicked is; else that alone.
 */
internal fun Session.besideWaiting(row: Selection): Selection = if (view.waiting != null && isProfileRow(row) && profilesPicked() != null) {
    toggledRow(view.selection, row, isProfile = ::isProfileRow)
} else {
    row
}
