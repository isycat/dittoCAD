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
 * What each tool that works on picks waits for when chosen with nothing it can work on picked. Every one is offered
 * whatever is picked, nothing included, and none is greyed out for want of a pick.
 */
internal object WaitingTools {
    val NEEDS: Map<String, String> = mapOf(
        Commands.FILLET to "Pick edges, faces or volumes to round",
        Commands.CHAMFER to "Pick edges, faces or volumes to chamfer",
        Commands.SHELL to "Pick the faces to open, or a volume to hollow",
        Commands.DRAFT to "Pick the faces to draft",
        Commands.CUT to "Pick the volumes to cut",
        Commands.CUT_WITH_FACE to "Pick a flat face to cut with",
        Commands.PRESS_PULL to "Pick the faces to move",
        Commands.TURN_FACE to "Pick a flat face, and an edge or a line to rotate it about",
        Commands.MAKE_PARALLEL to "Pick two flat faces",
        Commands.HOLD_DISTANCE to "Pick two parallel faces",
        Commands.MAKE_COINCIDENT to "Pick two parallel faces",
        Commands.MAKE_CONCENTRIC to "Pick two round faces",
        Commands.MAKE_TANGENT to "Pick a round face and another face",
        Commands.HOLD_RADIUS to "Pick a round face",
        Commands.HOLD_DIAMETER to "Pick a round face",
        Commands.JOIN to "Pick a face on each of two parts",
        Commands.ADD_STOPS to "Pick a face on each of two parts",
        Commands.PATTERN to "Pick a volume and a construction line",
        Commands.MIRROR to "Pick a volume and a construction plane",
        SketchCommands.EXTRUDE to "Pick a sketch or a flat face",
        SketchCommands.CUT to "Pick a sketch",
        SketchCommands.REVOLVE to "Pick a sketch",
        SketchCommands.SWEEP to "Pick a sketch",
        MoveCommands.MOVE to "Pick what to move",
        MoveCommands.ROTATE to "Pick what to rotate",
        MoveCommands.SCALE to "Pick what to scale",
        MoveCommands.SET_ORIGIN to "Pick what to set the origin of",
    )

    /**
     * [command] made to open and wait for its picks where what is picked is not enough: available in any part with no
     * sketch or tool open, offered beside the selection only where the selection is enough for it.
     */
    fun waiting(command: Command): Command {
        val needs = NEEDS[command.id] ?: return command
        return Command(
            command.id,
            command.title,
            command.category,
            command.icon,
            forSelection = command.forSelection,
            available = { command.available(it) || it.front?.opensWaiting() == true },
            looks = command.looks,
            inBar = command.inBar,
            offeredFor = { command.available(it) && command.offeredFor(it) },
            onPicks = command.available,
            needs = command.needs,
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
}

/** Closes the tool waiting, nothing made, and picks again what was picked as it opened. */
internal fun Session.cancelWaiting() {
    val tool = view.waiting ?: return
    view.waiting = null
    view.select(tool.before)
}
