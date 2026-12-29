package dittocad.ui

import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.compose.ditto.Tool

/** Marks the action bar while it offers what can be made. */
const val CREATE_BAR = "create-bar"

/**
 * What can be made in the part: a sketch, a box, a cylinder, a construction plane, line and point, and an element, each
 * its command's icon, lit while it waits for its place.
 */
internal fun createTools(workspace: Workspace, session: Session): List<Tool> =
    CREATES.mapNotNull { id -> workspace.commandsById[id] }.map { command ->
        val lit = command.id == SketchCommands.NEW_SKETCH && session.view.sketch.placing
        val enabled = command.available(workspace)
        val held = HoldTools.of(command.id)
        if (held == null) {
            Tool(command.title, checkNotNull(command.icon), keysFor(workspace, command.id), lit, enabled) {
                workspace.runCommand(command.id)
            }
        } else {
            heldTool(workspace, held, checkNotNull(command.icon), command.title, enabled = enabled)
        }
    }

/**
 * The button of [tool], done more than one way (docs/ux-standards.md §3): a click taps it ([HoldTool.tool]); a right
 * click, a held press or a click on its corner opens its ways, each with its letter. Lit while [lit], and while its key
 * is held past the long-press time, so the hold is seen to be taken.
 */
internal fun heldTool(
    workspace: Workspace,
    tool: HoldTool,
    icon: ImageVector,
    title: String,
    lit: Boolean = false,
    enabled: Boolean = true,
) = Tool(
    title,
    icon,
    if (enabled && workspace.hasHoldMenu(tool)) ({ holdMenuOf(workspace, tool) { workspace.runCommand(it.id) } }) else null,
    keysFor(workspace, tool.tool),
    lit || workspace.holdMenus.open == tool || workspace.heldKeys.holding(tool.tool),
    enabled,
) { workspace.runCommand(tool.tool) }

/**
 * The keys that run [command]: its own, or for a way of a hold menu without keys of its own, its tool's keys and then
 * its letter in the menu, "P F" (report 627): keys pressed one after another are written with a space between them,
 * never a comma, which would read as separate shortcuts (owner, 2026-11-24). Null where no keys reach it.
 */
fun keysReaching(workspace: Workspace, command: String): String? = workspace.keymap.keysFor(command)
    ?: HoldTools.menuOf(command)?.let { (tool, way) -> workspace.keymap.keysFor(tool.tool)?.let { "$it ${way.letter}" } }

// What the bar offers, in its order.
private val CREATES =
    listOf(
        SketchCommands.NEW_SKETCH,
        Commands.ADD_BOX,
        Commands.ADD_CYLINDER,
        Commands.ADD_PRISM,
        Commands.ADD_SPHERE,
        Commands.ADD_CODE,
        Commands.ADD_PLANE,
        Commands.ADD_LINE,
        Commands.ADD_POINT,
        Commands.NEW_ELEMENT,
    )
